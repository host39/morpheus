/** Sign-in with RSAuth. With OPAQUE the password never leaves the browser. */

import { ApiError, call } from "#web/api/client.ts";
import { endSession, getSession, startSession } from "#web/api/session.ts";

interface Details<T> {
  data: T;
}

interface SignedIn {
  token: string;
  user: { username: string; displayName: string };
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
  const opaque = await import("@serenity-kit/opaque");
  await opaque.ready;
  const { clientLoginState, startLoginRequest } = opaque.client.startLogin({ password });
  const started = await call<Details<{ login: string; credentialResponse: string }>>(
    "/auth/opaque/login/start",
    { method: "POST", body: { username, credentialRequest: startLoginRequest } },
  );
  const login = opaque.client.finishLogin({
    clientLoginState,
    loginResponse: started.data.credentialResponse,
    password,
  });
  if (!login) throw new ApiError(401, "INVALID_CREDENTIALS", "Wrong username or password.");
  const finished = await call<Details<SignedIn>>("/auth/opaque/login/finish", {
    method: "POST",
    body: { login: started.data.login, credentialFinalization: login.finishLoginRequest },
  });
  return finished.data;
}

export async function signIn(username: string, password: string) {
  const { token, user } = await openSession(username, password);
  startSession({ token, username: user.username, displayName: user.displayName });
}

export async function signOut() {
  await call("/auth/logout", { method: "POST" });
  endSession(false);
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
