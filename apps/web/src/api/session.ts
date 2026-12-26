/**
 * The session of this browser. Nights stay in the memory of the page
 * that shows them and are gone once the session ends.
 */

export interface Session {
  token: string;
  userId: string;
  username: string;
  /** The username entered at sign-in names the locally remembered vault. */
  typedUsername: string;
  displayName: string;
}

export interface SessionState {
  session: Session | null;
  /** The server ended the session, as opposed to signing out here. */
  ended: boolean;
}

const KEY = "morpheus.session";

const listeners = new Set<() => void>();
let state: SessionState = { session: read(), ended: false };

function read(): Session | null {
  try {
    const stored: Partial<Session> | null = JSON.parse(localStorage.getItem(KEY) ?? "null");
    if (
      !stored ||
      typeof stored.token !== "string" ||
      typeof stored.userId !== "string" ||
      typeof stored.username !== "string" ||
      typeof stored.typedUsername !== "string" ||
      typeof stored.displayName !== "string"
    )
      return null;
    return {
      token: stored.token,
      userId: stored.userId,
      username: stored.username,
      typedUsername: stored.typedUsername,
      displayName: stored.displayName,
    };
  } catch {
    return null;
  }
}

function change(next: SessionState) {
  state = next;
  for (const listener of listeners) listener();
}

export function getSession(): SessionState {
  return state;
}

export function subscribeSession(listener: () => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

export function startSession(session: Session) {
  localStorage.setItem(KEY, JSON.stringify(session));
  change({ session, ended: false });
}

export function endSession(ended: boolean) {
  localStorage.removeItem(KEY);
  change({ session: null, ended });
}

// Signing out in one tab signs out all of them.
if (typeof window !== "undefined") {
  window.addEventListener("storage", (event) => {
    if (event.key === KEY || event.key === null) change({ session: read(), ended: false });
  });
}
