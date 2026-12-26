/** Sign-in with RSAuth. With OPAQUE the password never leaves the browser. */

import { ApiError, call } from "#web/api/client.ts";
import { endSession, getSession, startSession } from "#web/api/session.ts";
import { checkVault, forgetSessionKey, unlock } from "#web/api/vault.ts";

interface Details<T> {
  data: T;
}

interface SignedIn {
  token: string;
  user: { id: string; username: string; displayName: string };
  /** Opens the encryption of an account whose password is a way to unlock it. Never sent. */
  exportKey: string;
}

/** One signed-in device of the account. */
export interface Device {
  id: string;
  current: boolean;
  createdAt: string;
  lastUsedAt: string;
  userAgent: string;
}

async function openSession(username: string, password: string): Promise<SignedIn> {
  // Half a megabyte that only the sign-in needs.
  const [opaque, { bindToServer }] = await Promise.all([
    import("@serenity-kit/opaque"),
    import("@rsauth/contracts"),
  ]);
  await opaque.ready;
  // Names this browser, so that strangers who guess the password lock only themselves out. It opens
  // nothing, and signing out keeps it.
  const place = `morpheus.device.${username.trim().toLowerCase()}`;
  const device = localStorage.getItem(place) ?? undefined;
  const { clientLoginState, startLoginRequest } = opaque.client.startLogin({ password });
  const started = await call<Details<{ login: string; credentialResponse: string }>>(
    "/auth/opaque/login/start",
    { method: "POST", body: { username, credentialRequest: startLoginRequest, device } },
  );
  const login = opaque.client.finishLogin({
    clientLoginState,
    loginResponse: started.data.credentialResponse,
    password,
  });
  if (!login) throw new ApiError(401, "INVALID_CREDENTIALS", "Wrong username or password.");
  const finished = await call<Details<Omit<SignedIn, "exportKey"> & { device?: string }>>(
    "/auth/opaque/login/finish",
    {
      method: "POST",
      body: {
        login: started.data.login,
        credentialFinalization: login.finishLoginRequest,
        // Worth nothing at another server that this one passes it on to.
        serverProof: await bindToServer(location.origin, login.sessionKey),
      },
    },
  );
  if (finished.data.user.username.toLowerCase() !== username.trim().toLowerCase()) {
    throw new ApiError(400, "ACCOUNT_MISMATCH", "The server returned a different account.");
  }
  if (finished.data.device) localStorage.setItem(place, finished.data.device);
  return { ...finished.data, exportKey: login.exportKey };
}

export async function signIn(username: string, password: string) {
  const { token, user, exportKey } = await openSession(username, password);
  const { id, displayName } = user;
  startSession({
    token,
    userId: id,
    username: user.username,
    typedUsername: username,
    displayName,
  });
  await checkVault(exportKey);
}

/** Unlocks with the password, which opens a session just for that. */
export async function unlockWithPassword(password: string) {
  const { token, exportKey } = await openSession(getSession().session?.username ?? "", password);
  try {
    await unlock("password", exportKey);
  } finally {
    await call("/auth/logout", { method: "POST", token });
  }
}

export async function signOut() {
  const { session } = getSession();
  if (!session) return;
  endSession(false);
  await Promise.all([
    call("/auth/logout", { method: "POST", token: session.token }),
    forgetSessionKey(),
  ]);
}

/** Lets an assistant read the nights (`docs/assistants.md`). */
export interface AccessToken {
  id: string;
  name: string;
  expiresAt: string;
  lastUsedAt?: string;
}

/** Null while the server does not allow access tokens. */
export async function listAccessTokens(): Promise<AccessToken[] | null> {
  try {
    return (await call<{ items: AccessToken[] }>("/auth/tokens")).items;
  } catch (error) {
    if (error instanceof ApiError && error.status === 404) return null;
    throw error;
  }
}

/** The server wants a recent sign-in for this, so the password opens a session just for it. */
export async function createAccessToken(name: string, expiresInDays: number, password: string) {
  const { token } = await openSession(getSession().session?.username ?? "", password);
  try {
    const created = await call<Details<{ token: string }>>("/auth/tokens", {
      method: "POST",
      body: { name, expiresInDays, scopes: ["read"] },
      token,
    });
    return created.data.token;
  } finally {
    await call("/auth/logout", { method: "POST", token });
  }
}

export function revokeAccessToken(id: string): Promise<void> {
  return call(`/auth/tokens/${encodeURIComponent(id)}`, { method: "DELETE" });
}

export async function listDevices(): Promise<Device[]> {
  const devices = await call<{ items: Device[] }>("/auth/sessions");
  return devices.items;
}

export function revokeDevice(id: string): Promise<void> {
  return call(`/auth/sessions/${encodeURIComponent(id)}`, { method: "DELETE" });
}
