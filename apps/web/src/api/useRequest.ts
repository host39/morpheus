import { useEffect, useState } from "react";
import { load } from "#web/api/vault.ts";

/** How often a page that stays open looks for nights that a phone synced. */
const REFRESH_MS = 5 * 60_000;

export interface Request<T> {
  /** The latest answer, which can belong to the previous path while `loading`. */
  data: T | null;
  error: Error | null;
  loading: boolean;
}

/**
 * Loads a path of the API, again when it or `key` changes, when the page comes back into view, and
 * every few minutes.
 */
export function useRequest<T>(path: string | null, key = ""): Request<T> {
  const [state, setState] = useState<Request<T>>({ data: null, error: null, loading: true });

  // biome-ignore lint/correctness/useExhaustiveDependencies: a new key loads again
  useEffect(() => {
    if (path === null) {
      setState({ data: null, error: null, loading: false });
      return;
    }
    let running: AbortController | null = null;
    const start = async () => {
      running?.abort();
      const controller = new AbortController();
      running = controller;
      try {
        const data = await load<T>(path, controller.signal);
        if (!controller.signal.aborted) setState({ data, error: null, loading: false });
      } catch (error) {
        if (controller.signal.aborted) return;
        setState({ data: null, error: error as Error, loading: false });
      }
    };
    const refresh = () => {
      if (document.visibilityState === "visible") start();
    };
    setState((state) => ({ ...state, loading: true }));
    start();
    document.addEventListener("visibilitychange", refresh);
    const timer = setInterval(refresh, REFRESH_MS);
    return () => {
      running?.abort();
      clearInterval(timer);
      document.removeEventListener("visibilitychange", refresh);
    };
  }, [path, key]);

  return state;
}
