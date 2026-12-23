/**
 * End-to-end encryption of the account (`docs/adr/003-web-viewer.md`). The server cannot read an
 * encrypted account, so the page fetches its records, and opens them and calculates everything
 * itself in `packages/viewer`. The key and the nights are only in the memory of this page.
 */

import type { SecurityKey, Viewer } from "#wasm/viewer.js";
import { ApiError, call, send } from "#web/api/client.ts";
import { getSession, subscribeSession } from "#web/api/session.ts";

export type WayKind = "password" | "passphrase" | "recovery_key" | "security_key";

/** One way to unlock the account. */
export interface Way {
  id: string;
  kind: WayKind;
  label: string;
}

/** The encrypted key of the account, as the server keeps it. */
export interface Header {
  kid: string;
  epoch: number;
  slots: Way[];
}

export interface Vault {
  /** The session that this is about. */
  token: string | undefined;
  /** `off` for an account that the server can read. */
  lock: "unknown" | "off" | "locked" | "open";
  ways: Way[];
  /** Why the server did not tell. */
  error: Error | null;
}

/** Recordings that are fetched at the same time. */
const MOST_AT_ONCE = 6;

const listeners = new Set<() => void>();
let vault: Vault = { token: undefined, lock: "unknown", ways: [], error: null };
let viewer: Viewer | null = null;
let cursor: string | null = null;
let updating: Promise<void> | null = null;

function change(next: Vault, opened: Viewer | null) {
  if (opened !== viewer) {
    viewer?.free();
    viewer = opened;
    cursor = null;
    updating = null;
  }
  vault = next;
  for (const listener of listeners) listener();
}

// The key and the nights go with the session.
subscribeSession(() => {
  if (viewer && vault.token !== currentToken()) {
    change({ token: undefined, lock: "unknown", ways: [], error: null }, null);
  }
});

export function getVault(): Vault {
  return vault;
}

export function subscribeVault(listener: () => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

/** Half a megabyte that only encrypted accounts need. */
async function loadWasm() {
  const wasm = await import("#wasm/viewer.js");
  await wasm.default();
  return wasm;
}

const place = (username: string) => `morpheus.vault.${username.toLowerCase()}`;

/** Notes the lowest epoch that the vault can have by now, so an older one is not believed. */
function remember(username: string, epoch: number) {
  localStorage.setItem(place(username), String(epoch));
}

function currentName(): string {
  return getSession().session?.username ?? "";
}

/** Null while the account is not encrypted. */
async function readHeader(token?: string, username = currentName()): Promise<Header | null> {
  let header: Header;
  try {
    header = (await call<{ data: Header }>("/auth/vault", { token })).data;
  } catch (error) {
    if (error instanceof ApiError && error.status === 404) return null;
    throw error;
  }
  if (header.epoch < Number(localStorage.getItem(place(username)))) {
    throw new Error(
      "The server has an earlier state of the encryption than this browser saw. Ask whoever runs the server whether a backup was restored.",
    );
  }
  return header;
}

function currentToken(): string | undefined {
  return getSession().session?.token;
}

/** Finds out whether the account is encrypted, and locks the page when its key was replaced. */
export async function checkVault() {
  const token = currentToken();
  const opened = vault.token === token ? viewer : null;
  try {
    const header = await readHeader();
    if (token !== currentToken()) return;
    if (!header) {
      change({ token, lock: "off", ways: [], error: null }, null);
      return;
    }
    const isOpen = opened !== null && opened === viewer && opened.isCurrent(JSON.stringify(header));
    if (isOpen) remember(currentName(), header.epoch);
    const lock = isOpen ? "open" : "locked";
    change({ token, lock, ways: header.slots, error: null }, isOpen ? opened : null);
  } catch (error) {
    if (token !== currentToken()) return;
    // An open page stays open while the server is away.
    if (vault.token === token && vault.lock !== "unknown") throw error;
    change({ token, lock: "unknown", ways: [], error: error as Error }, null);
  }
}

/** `secret` is what `Viewer.unlock` in `packages/viewer` expects for this kind of way. */
export async function unlock(
  kind: WayKind,
  secret: string,
  token = currentToken(),
  username = currentName(),
) {
  const header = await readHeader(token, username);
  if (!header) {
    change({ token, lock: "off", ways: [], error: null }, null);
    return;
  }
  const retired = await call<{ items: unknown[] }>("/auth/vault/retired", { token });
  const { Viewer } = await loadWasm();
  const opened = Viewer.unlock(JSON.stringify(header), JSON.stringify(retired.items), kind, secret);
  remember(username, header.epoch);
  change({ token, lock: "open", ways: header.slots, error: null }, opened);
}

/** Answers a path of the API, from the server or from the opened records of this page. */
export async function load<T>(path: string, signal: AbortSignal): Promise<T> {
  if (!viewer) {
    try {
      return await call<T>(path, { signal });
    } catch (error) {
      // Encryption was turned on since the page was opened.
      if (error instanceof ApiError && error.code === "ACCOUNT_ENCRYPTED") await checkVault();
      throw error;
    }
  }
  updating ??= update(viewer).finally(() => {
    updating = null;
  });
  await updating;
  signal.throwIfAborted();
  return calculate<T>(requireViewer(), path, signal);
}

function requireViewer(): Viewer {
  if (!viewer) throw new ApiError(0, "LOCKED", "Unlock your nights first.");
  return viewer;
}

/** Fetches what changed since the last time, and notices another key. */
async function update(opened: Viewer) {
  await checkVault();
  let more = true;
  while (more && viewer === opened) {
    const query = cursor ? `?cursor=${encodeURIComponent(cursor)}` : "";
    try {
      const text = await (await send(`/v1/records${query}`)).text();
      if (viewer !== opened) return;
      const page: { cursor: string; more: boolean } = JSON.parse(text);
      opened.addPage(text);
      cursor = page.cursor;
      more = page.more;
    } catch (error) {
      if (!(error instanceof ApiError) || error.code !== "CURSOR_UNKNOWN" || !cursor) throw error;
      // The account was emptied or restored, so everything is read again.
      if (viewer !== opened) return;
      opened.clear();
      cursor = null;
    }
  }
}

async function calculate<T>(opened: Viewer, path: string, signal: AbortSignal): Promise<T> {
  while (true) {
    const answer: { ready?: T; missing?: string[] } = JSON.parse(report(opened, path));
    if (!answer.missing) return answer.ready as T;
    const missing = answer.missing;
    const fetchNext = async () => {
      for (let id = missing.pop(); id; id = missing.pop()) {
        const recording = await readRecording(id, signal);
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
async function readRecording(id: string, signal: AbortSignal): Promise<string | undefined> {
  try {
    return await (await send(`/v1/recordings/${id}`, { signal })).text();
  } catch (error) {
    if (error instanceof ApiError && error.status === 404) return undefined;
    throw error;
  }
}

/** Everything in the account in plain text, one record per line. */
export async function exportRecords(): Promise<Blob> {
  const response = await send("/v1/export");
  const opened = viewer;
  if (!opened) return response.blob();
  const lines = (await response.text()).split("\n").filter(Boolean);
  if (requireViewer() !== opened) throw new ApiError(0, "LOCKED", "Unlock your nights first.");
  return new Blob(lines.map((line) => `${openLine(opened, line)}\n`));
}

/** A record that does not open stays as it is, so that the file has everything there is. */
function openLine(opened: Viewer, line: string): string {
  try {
    return opened.openLine(line);
  } catch {
    return line;
  }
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

export async function unlockWithSecurityKey() {
  const [{ askForSecurityKey }, header] = await Promise.all([loadWasm(), readHeader()]);
  const answer = await askKey(askForSecurityKey(JSON.stringify(header), location.hostname));
  await unlock("security_key", answer);
}

async function askKey(options: string): Promise<string> {
  const publicKey = PublicKeyCredential.parseRequestOptionsFromJSON(JSON.parse(options));
  return readAnswer(navigator.credentials.get({ publicKey }));
}

/** Browsers explain what happened to developers only. */
async function readAnswer(asked: Promise<Credential | null>): Promise<string> {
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
  if (answer instanceof PublicKeyCredential) return JSON.stringify(answer.toJSON());
  throw new Error("The security key did not answer. Try again.");
}

/** Makes a security key a way to unlock the account on this site. */
export async function addSecurityKey(label: string) {
  const { SecurityKey } = await loadWasm();
  const key = new SecurityKey(location.hostname);
  try {
    await createCredential(key);
    await changeVault((opened, header) => opened.addSecurityKey(header, key, label));
  } finally {
    key.free();
  }
}

async function createCredential(key: SecurityKey) {
  const { session } = getSession();
  const header = JSON.stringify(await readHeader());
  const options = key.askToCreate(header, session?.userId ?? "", session?.username ?? "");
  const publicKey = PublicKeyCredential.parseCreationOptionsFromJSON(JSON.parse(options));
  const question = key.readCreated(await readAnswer(navigator.credentials.create({ publicKey })));
  if (question) key.readAnswer(await askKey(question));
}

export function removeSecurityKey(id: string): Promise<void> {
  return changeVault((opened, header) => opened.removeSecurityKey(header, id));
}

async function changeVault(write: (opened: Viewer, header: string) => string) {
  const header = JSON.stringify(await readHeader());
  const body = JSON.parse(write(requireViewer(), header));
  await call("/auth/vault", { method: "PATCH", body });
  // A server that keeps the earlier vault after this answer is not believed.
  remember(currentName(), body.epoch + 1);
  await checkVault();
}
