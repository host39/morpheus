import { endSession, getSession } from "#web/api/session.ts";

export class ApiError extends Error {
  readonly status: number;
  readonly code: string;

  constructor(status: number, code: string, message: string) {
    super(message);
    this.status = status;
    this.code = code;
  }
}

interface Options {
  method?: "GET" | "POST" | "PUT" | "PATCH" | "DELETE";
  body?: unknown;
  signal?: AbortSignal;
  /** Instead of the session of this browser. */
  token?: string;
}

/** Calls the server of this page. A session that ended there ends here at once. */
export async function send(path: string, options: Options = {}): Promise<Response> {
  const { method = "GET", body, signal, token = getSession().session?.token } = options;
  const headers = new Headers();
  if (token) headers.set("Authorization", `Bearer ${token}`);
  if (body !== undefined) headers.set("Content-Type", "application/json");
  let response: Response;
  try {
    response = await fetch(`/api${path}`, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
      signal,
    });
  } catch (error) {
    if (signal?.aborted) throw error;
    throw new ApiError(0, "UNREACHABLE", "The server cannot be reached.");
  }
  if (response.ok) return response;
  const answer = await response.json().catch(() => null);
  const error = new ApiError(
    response.status,
    answer?.code ?? "UNKNOWN",
    answer?.error ?? `The server answered with an error (${response.status}).`,
  );
  // Another session may have started since the request was sent.
  const current = getSession().session?.token;
  if (error.status === 401 && error.code === "UNAUTHORIZED" && token && token === current) {
    endSession(true);
  }
  throw error;
}

export async function call<T>(path: string, options?: Options): Promise<T> {
  const response = await send(path, options);
  return response.status === 204 ? (undefined as T) : response.json();
}
