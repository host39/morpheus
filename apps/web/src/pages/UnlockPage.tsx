import { type FormEvent, useEffect, useState } from "react";
import { signOut, unlockWithPassword } from "#web/api/auth.ts";
import {
  getVault,
  hasSecurityKeys,
  unlock,
  unlockWithSecurityKey,
  type WayKind,
} from "#web/api/vault.ts";
import { WAY_LABELS } from "#web/format.ts";
import { Logo } from "#web/parts/Logo.tsx";
import { Problem } from "#web/parts/Problem.tsx";

/** In the order in which they are offered. */
const KINDS: WayKind[] = ["password", "security_key", "passphrase", "recovery_key"];

/** An encrypted account has no nights to show until the page has the key. */
export function UnlockPage() {
  const kinds = KINDS.filter(
    (kind) =>
      getVault().ways.some((way) => way.kind === kind) &&
      (kind !== "security_key" || hasSecurityKeys()),
  );
  const [kind, setKind] = useState(kinds[0] ?? "recovery_key");
  const [secret, setSecret] = useState("");
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState<Error | null>(null);
  useEffect(() => {
    document.title = "Unlock · Morpheus";
  }, []);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setBusy(true);
    setProblem(null);
    try {
      if (kind === "password") await unlockWithPassword(secret);
      else if (kind === "security_key") await unlockWithSecurityKey();
      else await unlock(kind, secret);
    } catch (error) {
      setProblem(error as Error);
      setBusy(false);
    }
  };

  return (
    <main className="sign-in">
      <form className="fields" onSubmit={submit}>
        <div className="brand">
          <Logo />
          Morpheus
        </div>
        <h1>Unlock Your Nights</h1>
        <p>
          This account is encrypted, and the server cannot read it. Your nights are opened in this
          page only, until you close or reload it.
        </p>
        <label>
          Unlock With
          <select
            value={kind}
            onChange={(event) => {
              setKind(event.target.value as WayKind);
              setSecret("");
              setProblem(null);
            }}
          >
            {kinds.map((kind) => (
              <option key={kind} value={kind}>
                {WAY_LABELS[kind]}
              </option>
            ))}
          </select>
        </label>
        {kind !== "security_key" && (
          <label>
            {WAY_LABELS[kind]}
            <input
              type="password"
              autoComplete={kind === "password" ? "current-password" : "off"}
              required
              value={secret}
              onChange={(event) => setSecret(event.target.value)}
            />
          </label>
        )}
        {problem && <Problem error={problem} />}
        <button type="submit" className="primary" disabled={busy}>
          {busy ? "Unlocking…" : "Unlock"}
        </button>
        <button type="button" onClick={() => signOut().catch(setProblem)}>
          Sign Out
        </button>
      </form>
    </main>
  );
}
