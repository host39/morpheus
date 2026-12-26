import { type FormEvent, useEffect, useState, useSyncExternalStore } from "react";
import {
  type AccessToken,
  createAccessToken,
  listAccessTokens,
  revokeAccessToken,
} from "#web/api/auth.ts";
import { getVault, subscribeVault } from "#web/api/vault.ts";
import { formatDate, formatMoment } from "#web/format.ts";
import { Problem } from "#web/parts/Problem.tsx";

const LIFETIMES = [
  { name: "30 Days", days: 30 },
  { name: "90 Days", days: 90 },
  { name: "1 Year", days: 365 },
];

/** Access tokens for assistants that ask this server about the nights. */
export function Assistants() {
  const { access } = useSyncExternalStore(subscribeVault, getVault);
  const hosted = access === "server";
  const [tokens, setTokens] = useState<AccessToken[] | null>(null);
  const [adding, setAdding] = useState(false);
  const [created, setCreated] = useState<string | null>(null);
  const [problem, setProblem] = useState<Error | null>(null);
  const load = () => listAccessTokens().then(setTokens, setProblem);
  // biome-ignore lint/correctness/useExhaustiveDependencies: loads once
  useEffect(() => {
    load();
  }, []);

  const revoke = (id: string) => {
    setProblem(null);
    setCreated(null);
    revokeAccessToken(id).then(load, setProblem);
  };

  const finish = (token: string) => {
    setAdding(false);
    setCreated(token);
    load();
  };

  if (!tokens) return problem && <Problem error={problem} />;
  return (
    <section>
      <h3>Assistants</h3>
      <p className="hint">
        {hosted
          ? "An assistant with an access token can read your nights, trends and alarms. Your private notes stay private."
          : "Hosted assistants are available when the server can open your data."}
      </p>
      <ul className="devices">
        {tokens.map((token) => (
          <li key={token.id}>
            <span>
              {token.name} · Until {formatDate(token.expiresAt.slice(0, 10))} ·{" "}
              {token.lastUsedAt
                ? `Last Used ${formatMoment(Date.parse(token.lastUsedAt))}`
                : "Not Used Yet"}
            </span>
            <button
              type="button"
              aria-label={`Revoke ${token.name}`}
              onClick={() => revoke(token.id)}
            >
              Revoke
            </button>
          </li>
        ))}
      </ul>
      {hosted && created && <CreatedToken token={created} />}
      {hosted &&
        (adding ? (
          <TokenForm onCreate={finish} onCancel={() => setAdding(false)} />
        ) : (
          <button
            type="button"
            onClick={() => {
              setCreated(null);
              setAdding(true);
            }}
          >
            Connect An Assistant
          </button>
        ))}
      {problem && <Problem error={problem} />}
    </section>
  );
}

function CreatedToken({ token }: { token: string }) {
  return (
    <div role="status">
      <p className="hint">Copy the token now. It is not shown again.</p>
      <code className="secret" data-testid="token">
        {token}
      </code>
      <p className="hint">The assistant connects to this address and sends the token.</p>
      <code className="secret">{`${location.origin}/mcp`}</code>
    </div>
  );
}

function TokenForm(props: { onCreate: (token: string) => void; onCancel: () => void }) {
  const [name, setName] = useState("");
  const [days, setDays] = useState(90);
  const [password, setPassword] = useState("");
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState<Error | null>(null);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setBusy(true);
    setProblem(null);
    try {
      props.onCreate(await createAccessToken(name.trim(), days, password));
    } catch (error) {
      setProblem(error as Error);
      setBusy(false);
    }
  };

  return (
    <form className="fields" onSubmit={submit}>
      <label>
        Name Of The Assistant
        <input
          required
          maxLength={64}
          value={name}
          onChange={(event) => setName(event.target.value)}
        />
      </label>
      <label>
        Valid For
        <select value={days} onChange={(event) => setDays(Number(event.target.value))}>
          {LIFETIMES.map((lifetime) => (
            <option key={lifetime.days} value={lifetime.days}>
              {lifetime.name}
            </option>
          ))}
        </select>
      </label>
      <label>
        Your Password
        <input
          type="password"
          autoComplete="current-password"
          required
          value={password}
          onChange={(event) => setPassword(event.target.value)}
        />
      </label>
      {problem && <Problem error={problem} />}
      <div className="actions">
        <button type="submit" className="primary" disabled={busy}>
          {busy ? "Creating…" : "Create Token"}
        </button>
        <button type="button" onClick={props.onCancel}>
          Cancel
        </button>
      </div>
    </form>
  );
}
