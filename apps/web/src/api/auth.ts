/** Sign-in with RSAuth. With OPAQUE the password never leaves the browser. */

import { ApiError, call } from "#web/api/client.ts";
import { endSession, startSession } from "#web/api/session.ts";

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

export async function signIn(username: string, password: string) {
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
  const { token, user } = finished.data;
  startSession({ token, username: user.username, displayName: user.displayName });
}

export async function signOut() {
  await call("/auth/logout", { method: "POST" });
  endSession(false);
}

export async function listDevices(): Promise<Device[]> {
  const devices = await call<{ items: Device[] }>("/auth/sessions");
  return devices.items;
}

export function revokeDevice(id: string): Promise<void> {
  return call(`/auth/sessions/${encodeURIComponent(id)}`, { method: "DELETE" });
}
