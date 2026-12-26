import { type FormEvent, useEffect, useState } from "react";
import { signIn } from "#web/api/auth.ts";
import { LockIcon } from "#web/parts/icons.tsx";
import { Logo } from "#web/parts/Logo.tsx";
import { Problem } from "#web/parts/Problem.tsx";

export function SignInPage({ ended, keyProblem }: { ended: boolean; keyProblem: Error | null }) {
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState<Error | null>(null);
  useEffect(() => {
    document.title = "Sign In · Morpheus";
  }, []);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setBusy(true);
    setProblem(null);
    try {
      await signIn(username.trim(), password);
    } catch (error) {
      setProblem(error as Error);
      setBusy(false);
    }
  };

  return (
    <main className="sign-in">
      <header>
        <Logo />
        <h1>Morpheus</h1>
        <p>Your nights, from your own server.</p>
      </header>
      {ended && (
        <section className="ended" role="status">
          <h2>
            <LockIcon /> Session Ended
          </h2>
          <p>Your sign-in expired, so your nights are hidden. Sign in again to see them.</p>
        </section>
      )}
      {keyProblem && (
        <p role="alert">
          The browser could not clear its saved key. Clear this site's browser data on a shared
          device.
        </p>
      )}
      <form className="fields" onSubmit={submit}>
        <label>
          Username
          <input
            autoComplete="username"
            autoCapitalize="none"
            required
            value={username}
            onChange={(event) => setUsername(event.target.value)}
          />
        </label>
        <label>
          Password
          <input
            type="password"
            autoComplete="current-password"
            required
            value={password}
            onChange={(event) => setPassword(event.target.value)}
          />
        </label>
        {problem && <Problem error={problem} />}
        <button type="submit" className="primary" disabled={busy}>
          {busy ? "Signing In…" : "Sign In"}
        </button>
        <p className="hint">Use the account that you created in the app on your phone.</p>
      </form>
    </main>
  );
}
