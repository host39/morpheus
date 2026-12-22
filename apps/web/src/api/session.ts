/**
 * The session of this browser. Only the session is stored. Nights stay in the memory of the page
 * that shows them and are gone once the session ends.
 */

export interface Session {
  token: string;
  userId: string;
  username: string;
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
    return JSON.parse(localStorage.getItem(KEY) ?? "null");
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
