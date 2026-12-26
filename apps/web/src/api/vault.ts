/** An account session owns the keys and the in-memory report reader for its sealed records. */

import type {
  Access,
  Header,
  Keys,
  Memory,
  RetiredKey,
  Secret,
  Slot,
} from "#wasm/rsauth/ts/index.ts";
import type { KeptKeys } from "#wasm/rsauth/ts/kept.ts";
import type { Viewer } from "#wasm/viewer.js";
import { ApiError, call, send } from "#web/api/client.ts";
import { endSession, getSession, type Session, subscribeSession } from "#web/api/session.ts";

export type WayKind = Exclude<Slot["kind"], "server">;
type Way = Slot & { kind: WayKind };

export interface Vault {
  token: string | undefined;
  lock: "unknown" | "locked" | "open";
  access: Access | null;
  ways: Way[];
  error: Error | null;
}

/** Recordings that are fetched at the same time. */
const MOST_AT_ONCE = 6;
const listeners = new Set<() => void>();
const empty = (token?: string, error: Error | null = null): Vault => ({
  token,
  lock: "unknown",
  access: null,
  ways: [],
  error,
});

let vault = empty();
let viewer: Viewer | null = null;
let viewerKey: Keys | null = null;
let cursor: string | null = null;
let updating: { opened: Viewer; pending: Promise<void> } | null = null;
let keeper: { token: string; storage: KeptKeys } | null = null;
let work: Promise<unknown> = Promise.resolve();
let cleanup: Promise<void> = Promise.resolve();

function withinVault<T>(act: () => Promise<T>): Promise<T> {
  const pending = work.then(act);
  work = pending.catch(() => undefined);
  return pending;
}

function change(next: Vault, reader: { viewer: Viewer; key: Keys } | null) {
  const opened = reader?.viewer ?? null;
  if (opened !== viewer) {
    viewer?.free();
    viewer = opened;
    cursor = null;
    updating = null;
  }
  viewerKey = reader?.key ?? null;
  vault = next;
  for (const listener of listeners) listener();
}

function forget() {
  // Vault work can be waiting on the network or an authenticator during sign-out.
  cleanup = cleanup
    .catch(() => undefined)
    .then(async () => {
      const { forgetKept } = await import("#wasm/rsauth/ts/kept.ts");
      await forgetKept(location.origin);
    });
  // Callers can still await the rejection and present it at explicit sign-out.
  cleanup.catch((error: unknown) => {
    if (!getSession().session) {
      change(
        empty(undefined, error instanceof Error ? error : new Error("Key storage failed.")),
        null,
      );
    }
  });
}

export function forgetSessionKey(): Promise<void> {
  return cleanup;
}

let sessionToken = getSession().session?.token;

subscribeSession(() => {
  const token = getSession().session?.token;
  if (token === sessionToken) return;
  const previous = sessionToken;
  sessionToken = token;
  keeper?.storage.close();
  keeper = null;
  change(empty(token), null);
  if (!token || previous) forget();
});

if (typeof window !== "undefined" && !sessionToken) forget();

export function getVault(): Vault {
  return vault;
}

export function subscribeVault(listener: () => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

function requireSession(): Session {
  const { session } = getSession();
  if (!session) throw new ApiError(401, "UNAUTHORIZED", "Sign in first.");
  return session;
}

function checkSession(session: Session) {
  if (getSession().session?.token !== session.token) {
    throw new DOMException("The session changed.", "AbortError");
  }
}

async function rsVault() {
  const api = await import("#wasm/rsauth/ts/index.ts");
  await api.loadVault();
  return api;
}

async function reportWasm() {
  const wasm = await import("#wasm/viewer.js");
  await wasm.default();
  return wasm;
}

async function keptFor(session: Session): Promise<KeptKeys> {
  if (keeper?.token === session.token) return keeper.storage;
  const cleared = await cleanup.then(
    () => true,
    () => false,
  );
  const { keepUnlocked } = await import("#wasm/rsauth/ts/kept.ts");
  checkSession(session);
  const storage = await keepUnlocked(location.origin, session.userId, () => {
    if (getSession().session?.token === session.token) endSession(true);
  });
  try {
    checkSession(session);
    // If the previous cleanup failed, do not load a key left by the old sign-in.
    if (!cleared) await storage.drop();
    checkSession(session);
  } catch (error) {
    storage.close();
    throw error;
  }
  keeper = { token: session.token, storage };
  return storage;
}

function readMemory(place: string): Memory {
  return JSON.parse(localStorage.getItem(place) ?? "null");
}

async function readHeader(token: string): Promise<Header | null> {
  try {
    return (await call<{ data: Header }>("/auth/vault", { token })).data;
  } catch (error) {
    if (error instanceof ApiError && error.status === 404 && error.code === "VAULT_MISSING") {
      return null;
    }
    throw error;
  }
}

async function fetchVault(token: string) {
  const header = await readHeader(token);
  const retired = (await call<{ items: RetiredKey[] }>("/auth/vault/retired", { token })).items;
  return { header, retired };
}

function memoryPlace(api: Awaited<ReturnType<typeof rsVault>>, session: Session): string {
  return `morpheus.vault.${api.memoryPlace(location.origin, session.typedUsername)}`;
}

function bindMemory(
  api: Awaited<ReturnType<typeof rsVault>>,
  place: string,
  state: { header: Header; retired: RetiredKey[]; key: Keys },
) {
  // Read just before writing, so a response from another tab cannot lower the remembered state.
  const current = api.standing(state.key, readMemory(place), state.header, state.retired);
  if (current.standing !== "ready") throw new Error("The vault is no longer current.");
  localStorage.setItem(place, JSON.stringify(current.memory));
}

async function activate(
  session: Session,
  api: Awaited<ReturnType<typeof rsVault>>,
  storage: KeptKeys,
  place: string,
  header: Header,
  retired: RetiredKey[],
  key: Keys,
) {
  checkSession(session);
  bindMemory(api, place, { header, retired, key });
  const next: Vault = {
    token: session.token,
    lock: "open",
    access: header.slots.some(({ kind }) => kind === "server") ? "server" : "only_my_devices",
    ways: header.slots.filter((way): way is Way => way.kind !== "server"),
    error: null,
  };
  if (header.slots.some(({ kind, stale }) => kind === "server" && stale)) {
    const { data } = await call<{ data: { publicKey: string } }>("/auth/vault/server", {
      token: session.token,
    });
    checkSession(session);
    bindMemory(api, place, { header, retired, key });
    await call("/auth/vault/server", {
      method: "PUT",
      body: api.repair(key, header, data.publicKey, session.userId),
      token: session.token,
    });
    checkSession(session);
  }
  if (viewer && viewerKey === key && vault.token === session.token) {
    change(next, { viewer, key });
    return;
  }
  const { Viewer } = await reportWasm();
  checkSession(session);
  // A concurrent tab may have accepted a newer vault while the report engine was loading.
  bindMemory(api, place, { header, retired, key });
  await storage.save(key);
  checkSession(session);
  bindMemory(api, place, { header, retired, key });
  change(next, { viewer: Viewer.fromKey(key, JSON.stringify(retired)), key });
}

async function createDefaultVault(
  api: Awaited<ReturnType<typeof rsVault>>,
  session: Session,
  memory: Memory,
): Promise<Keys | null> {
  const { token, userId } = session;
  const [{ data: next }, { data: server }] = await Promise.all([
    call<{ data: { epoch: number } }>("/auth/vault/next", { token }),
    call<{ data: { publicKey: string } }>("/auth/vault/server", { token }),
  ]);
  checkSession(session);
  const key = api.generateKeys();
  const identity = api.generateIdentity(userId);
  const body = api.createVault(
    key,
    identity,
    [],
    server.publicKey,
    Math.max(next.epoch, (memory?.epoch ?? 0) + 1),
  );
  try {
    await call("/auth/vault", { method: "POST", body, token });
    return key;
  } catch (error) {
    if (error instanceof ApiError && error.code === "VAULT_EXISTS") return null;
    throw error;
  }
}

async function serverKey(
  api: Awaited<ReturnType<typeof rsVault>>,
  session: Session,
  place: string,
  header: Header,
): Promise<Keys> {
  const device = new api.DeviceKey();
  try {
    const { data } = await call<{ data: { kid: string; sealed: string } }>("/auth/vault/open", {
      method: "POST",
      body: { deviceKey: device.publicKey() },
      token: session.token,
    });
    checkSession(session);
    if (data.kid !== header.kid) throw new Error("The server opened a different vault.");
    return device.open(readMemory(place), header, session.userId, data.sealed);
  } finally {
    device.free();
  }
}

function passwordKeys(
  api: Awaited<ReturnType<typeof rsVault>>,
  header: Header,
  exportKey: string,
  seen: number | null,
) {
  const slot = api.findPasswordSlot(header);
  if (!slot || slot.stale) return null;
  try {
    return api.open(
      header,
      slot.id,
      {
        kind: "password",
        exportKey: Uint8Array.from(
          atob(exportKey.replaceAll("-", "+").replaceAll("_", "/")),
          (byte) => byte.charCodeAt(0),
        ),
      },
      seen,
    );
  } catch (error) {
    if (api.isVaultError(error, "StalePassword") || api.isVaultError(error, "WrongSecret"))
      return null;
    throw error;
  }
}

async function refreshVault(exportKey?: string) {
  const session = requireSession();
  const api = await rsVault();
  checkSession(session);
  const storage = await keptFor(session);
  const place = memoryPlace(api, session);
  let { header, retired } = await fetchVault(session.token);
  let key = (vault.token === session.token ? viewerKey : null) ?? (await storage.load());
  checkSession(session);
  let current = api.standing(key, readMemory(place), header, retired);
  if (current.standing === "create") {
    key = await createDefaultVault(api, session, readMemory(place));
    ({ header, retired } = await fetchVault(session.token));
    checkSession(session);
    current = api.standing(key, readMemory(place), header, retired);
  }
  if (current.standing === "ask_server" && header) {
    if (key !== null) {
      change(empty(session.token), null);
      await storage.drop();
      checkSession(session);
    }
    key = await serverKey(api, session, place, header);
    current = api.standing(key, readMemory(place), header, retired);
  }
  if (current.standing === "locked" && exportKey && header) {
    key = passwordKeys(api, header, exportKey, readMemory(place)?.epoch ?? null);
    current = api.standing(key, readMemory(place), header, retired);
  }
  if (current.standing === "ready" && key && header) {
    await activate(session, api, storage, place, header, retired, key);
    return;
  }
  checkSession(session);
  if (current.standing !== "locked" || !header)
    throw new Error("The account vault is unavailable.");
  change(
    {
      token: session.token,
      lock: "locked",
      access: null,
      ways: header.slots.filter((way): way is Way => way.kind !== "server" && !way.stale),
      error: null,
    },
    null,
  );
  if (key !== null) await storage.drop();
}

function vaultProblem(token: string, error: unknown) {
  if (getSession().session?.token !== token) return;
  // Brief outages must not destroy an open report, but untrusted vault state does.
  if (error instanceof ApiError && error.code === "UNREACHABLE" && vault.lock === "open") return;
  if (error instanceof Error && error.name === "StartedOver") {
    void keeper?.storage.drop().catch(() => undefined);
  }
  change(
    empty(token, error instanceof Error ? error : new Error("The vault could not open.")),
    null,
  );
}

/** Loads or creates the vault for this session, then opens it when a verified key is available. */
export function checkVault(exportKey?: string): Promise<void> {
  const token = getSession().session?.token;
  return withinVault(async () => {
    if (!token || getSession().session?.token !== token) return;
    try {
      await refreshVault(exportKey);
    } catch (error) {
      vaultProblem(token, error);
    }
  });
}

/** Open an authenticated header using the selected slot. */
export function unlock(kind: Exclude<WayKind, "security_key">, value: string): Promise<void> {
  return unlockWith(async (api, header, seen) => {
    if (kind === "password") {
      const key = passwordKeys(api, header, value, seen);
      if (key) return key;
      throw new Error("This password does not unlock your nights.");
    }
    const secret: Secret =
      kind === "passphrase" ? { kind, passphrase: value } : { kind, recovery: value };
    let failed: unknown = new Error("This way is not available.");
    for (const slot of header.slots.filter((slot) => slot.kind === kind)) {
      try {
        return api.open(header, slot.id, secret, seen);
      } catch (error) {
        if (!api.isVaultError(error, "WrongSecret")) throw error;
        failed = error;
      }
    }
    throw failed;
  });
}

function unlockWith(
  getKey: (
    api: Awaited<ReturnType<typeof rsVault>>,
    header: Header,
    seen: number | null,
  ) => Promise<Keys>,
): Promise<void> {
  const session = requireSession();
  return withinVault(async () => {
    checkSession(session);
    const api = await rsVault();
    const storage = await keptFor(session);
    const { header, retired } = await fetchVault(session.token);
    if (!header) throw new Error("The account vault is unavailable.");
    checkSession(session);
    const place = memoryPlace(api, session);
    const key = await getKey(api, header, readMemory(place)?.epoch ?? null);
    await activate(session, api, storage, place, header, retired, key);
  });
}

/** Every report is calculated from sealed records in this browser. */
export async function load<T>(path: string, signal: AbortSignal): Promise<T> {
  const { token } = requireSession();
  const opened = await requireCurrentViewer(token);
  if (updating?.opened !== opened) {
    const pending = update(opened, token).finally(() => {
      if (updating?.pending === pending) updating = null;
    });
    updating = { opened, pending };
  }
  await updating.pending;
  signal.throwIfAborted();
  return calculate<T>(opened, path, signal, token);
}

async function requireCurrentViewer(token: string): Promise<Viewer> {
  try {
    return await withinVault(async () => {
      if (getSession().session?.token !== token) {
        throw new DOMException("The session changed.", "AbortError");
      }
      await refreshVault();
      return requireViewer();
    });
  } catch (error) {
    vaultProblem(token, error);
    throw error;
  }
}

function requireViewer(): Viewer {
  if (!viewer) throw new ApiError(0, "LOCKED", "Unlock your nights first.");
  return viewer;
}

/** Fetches only sealed record pages, across the same verified reader and session. */
async function update(opened: Viewer, token: string) {
  let more = true;
  while (more && viewer === opened) {
    const query = cursor ? `?cursor=${encodeURIComponent(cursor)}` : "";
    try {
      const text = await (await send(`/v1/records${query}`, { token })).text();
      if (viewer !== opened) return;
      const page: { cursor: string; more: boolean } = JSON.parse(text);
      if (page.more && (!page.cursor || page.cursor === cursor)) {
        throw new Error("The next page of records did not advance.");
      }
      opened.addPage(text);
      cursor = page.cursor;
      more = page.more;
    } catch (error) {
      if (!(error instanceof ApiError) || error.code !== "CURSOR_UNKNOWN" || !cursor) throw error;
      if (viewer !== opened) return;
      opened.clear();
      cursor = null;
    }
  }
}

async function calculate<T>(
  opened: Viewer,
  path: string,
  signal: AbortSignal,
  token: string,
): Promise<T> {
  while (true) {
    signal.throwIfAborted();
    if (requireViewer() !== opened) throw new DOMException("Another key", "AbortError");
    const answer: { ready?: T; missing?: string[] } = JSON.parse(report(opened, path));
    if (!answer.missing) return answer.ready as T;
    const missing = answer.missing;
    const fetchNext = async () => {
      for (let id = missing.pop(); id; id = missing.pop()) {
        const recording = await readRecording(id, signal, token);
        if (requireViewer() !== opened) throw new DOMException("Another key", "AbortError");
        opened.addRecording(id, recording);
      }
    };
    await Promise.all(Array.from({ length: MOST_AT_ONCE }, fetchNext));
  }
}

function report(opened: Viewer, path: string): string {
  const { pathname, searchParams } = new URL(path, "http://viewer");
  const from = searchParams.get("from") ?? "";
  const to = searchParams.get("to") ?? "";
  const tag = searchParams.get("tag") ?? undefined;
  switch (pathname) {
    case "/v1/account":
      return opened.describeAccount();
    case "/v1/nights":
      return opened.listNights(from, to);
    case "/v1/nights/search":
      return opened.searchNights(searchParams.get("text") ?? "", tag);
    case "/v1/trends":
      return opened.compareDays(from, to, tag);
    default:
      return describeNight(opened, pathname.replace("/v1/nights/", ""));
  }
}

function describeNight(opened: Viewer, id: string): string {
  try {
    return opened.describeNight(id);
  } catch (error) {
    if (!(error instanceof Error) || error.name !== "ENTITY_NOT_FOUND") throw error;
    throw new ApiError(404, error.name, error.message);
  }
}

/** Undefined while the phone has not sent it. */
async function readRecording(
  id: string,
  signal: AbortSignal,
  token: string,
): Promise<string | undefined> {
  try {
    return await (await send(`/v1/recordings/${id}`, { signal, token })).text();
  } catch (error) {
    if (error instanceof ApiError && error.status === 404) return undefined;
    throw error;
  }
}

/** Records the browser can open, with unreadable envelopes preserved. */
export async function exportRecords(): Promise<Blob> {
  const token = requireSession().token;
  const opened = await requireCurrentViewer(token);
  const response = await send("/v1/export", { token });
  const lines = (await response.text()).split("\n").filter(Boolean);
  if (requireViewer() !== opened) throw new ApiError(0, "LOCKED", "Unlock your nights first.");
  return new Blob(lines.map((line) => `${opened.openLine(line)}\n`));
}

/** Records that do not open here: damaged, or written by a newer app. */
export function countUnreadable(): number {
  return viewer?.countUnreadable() ?? 0;
}

/** Browsers offer security keys only on a site with HTTPS, or on this computer. */
export function hasSecurityKeys(): boolean {
  return (
    typeof PublicKeyCredential !== "undefined" &&
    typeof PublicKeyCredential.parseRequestOptionsFromJSON === "function"
  );
}

async function readAnswer(asked: Promise<Credential | null>): Promise<PublicKeyCredential> {
  let answer: Credential | null;
  try {
    answer = await asked;
  } catch (error) {
    const isKnown = error instanceof DOMException && error.name === "InvalidStateError";
    throw new Error(
      isKnown
        ? "This security key already unlocks your nights."
        : "The security key did not answer. Try again.",
    );
  }
  if (answer instanceof PublicKeyCredential) return answer;
  throw new Error("The security key did not answer. Try again.");
}

export function unlockWithSecurityKey(): Promise<void> {
  return unlockWith(async (api, header, seen) => {
    const options = api.securityKeyRequestOptions(location.hostname, header.slots);
    const publicKey = PublicKeyCredential.parseRequestOptionsFromJSON(options);
    const answer = await readAnswer(navigator.credentials.get({ publicKey }));
    return api.openWithSecurityKey(header, answer, seen).keys;
  });
}

/** Makes a security key a way to unlock the account on this site. */
export function addSecurityKey(label: string): Promise<void> {
  return editVault(async (api, session, header, keys) => {
    const salt = api.newPrfSalt();
    const site = location.hostname;
    const options = api.securityKeyCreationOptions(
      {
        rpId: site,
        rpName: "Morpheus",
        account: session.userId,
        name: session.username,
      },
      salt,
      header.slots,
    );
    const publicKey = PublicKeyCredential.parseCreationOptionsFromJSON(options);
    const made = api.readCreated(await readAnswer(navigator.credentials.create({ publicKey })));
    const ask = async () => {
      const options = api.securityKeyEvaluationOptions(site, made.credentialId, salt);
      const publicKey = PublicKeyCredential.parseRequestOptionsFromJSON(options);
      return api.readAsserted(await readAnswer(navigator.credentials.get({ publicKey }))).output;
    };
    const output = made.output ?? (await ask());
    const slot = api.securityKeySlot(
      keys,
      api.newSlotId(),
      label,
      made.credentialId,
      salt,
      output,
      site,
    );
    api.confirmSlot(keys, slot, { kind: "security_key", output: await ask() });
    return { insert: [slot] };
  });
}

export function removeSecurityKey(id: string): Promise<void> {
  return editVault(async (_api, _session, header) => {
    if (!header.slots.some((slot) => slot.id === id && slot.kind === "security_key")) {
      throw new Error("This security key is no longer available.");
    }
    return { remove: [id] };
  });
}

function editVault(
  edit: (
    api: Awaited<ReturnType<typeof rsVault>>,
    session: Session,
    header: Header,
    keys: Keys,
  ) => Promise<import("#wasm/rsauth/ts/index.ts").Edit>,
): Promise<void> {
  const session = requireSession();
  return withinVault(async () => {
    checkSession(session);
    const api = await rsVault();
    const { header, retired } = await fetchVault(session.token);
    const key = viewerKey;
    if (!header || !key || vault.token !== session.token) {
      throw new Error("Unlock your nights first.");
    }
    const place = memoryPlace(api, session);
    checkSession(session);
    bindMemory(api, place, { header, retired, key });
    const commands = await edit(api, session, header, key);
    checkSession(session);
    const next = api.change(key, header, commands, readMemory(place)?.epoch ?? null);
    await call("/auth/vault", { method: "PATCH", body: next.change, token: session.token });
    checkSession(session);
    bindMemory(api, place, { header: next.header, retired, key });
    await refreshVault();
  });
}
