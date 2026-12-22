import { type FormEvent, useState, useSyncExternalStore } from "react";
import {
  addSecurityKey,
  countUnreadable,
  getVault,
  hasSecurityKeys,
  removeSecurityKey,
  subscribeVault,
} from "#web/api/vault.ts";
import { WAY_LABELS } from "#web/format.ts";
import { Problem } from "#web/parts/Problem.tsx";

/** What the settings say about encryption. The phone turns it on and off, and has the records. */
export function Encryption() {
  const { lock, ways } = useSyncExternalStore(subscribeVault, getVault);
  const [adding, setAdding] = useState(false);
  const [problem, setProblem] = useState<Error | null>(null);
  if (lock !== "open") {
    return (
      <section>
        <h3>End-To-End Encryption</h3>
        <p className="hint">
          Off. The server can read your nights. Turn encryption on in the settings of the app on
          your phone.
        </p>
      </section>
    );
  }
  const unreadable = countUnreadable();

  const remove = (id: string) => {
    setProblem(null);
    removeSecurityKey(id).catch(setProblem);
  };

  return (
    <section>
      <h3>End-To-End Encryption</h3>
      <p className="hint">
        On. The server cannot read your nights, and this page calculates everything itself. Turn
        encryption off, replace the key or change the other ways to unlock on your phone.
      </p>
      {unreadable > 0 && (
        <p className="hint">
          {unreadable} {unreadable === 1 ? "record does" : "records do"} not open here. They are
          damaged, or a newer app wrote them.
        </p>
      )}
      <ul className="devices">
        {ways.map((way) => (
          <li key={way.id}>
            <span>
              {WAY_LABELS[way.kind]}
              {way.kind === "security_key" && ` · ${way.label}`}
            </span>
            {way.kind === "security_key" && (
              <button
                type="button"
                aria-label={`Remove ${way.label}`}
                onClick={() => remove(way.id)}
              >
                Remove
              </button>
            )}
          </li>
        ))}
      </ul>
      {adding ? (
        <SecurityKeyForm onClose={() => setAdding(false)} />
      ) : (
        hasSecurityKeys() && (
          <button type="button" onClick={() => setAdding(true)}>
            Add A Security Key
          </button>
        )
      )}
      {problem && <Problem error={problem} />}
    </section>
  );
}

function SecurityKeyForm({ onClose }: { onClose: () => void }) {
  const [name, setName] = useState("");
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState<Error | null>(null);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setBusy(true);
    setProblem(null);
    try {
      await addSecurityKey(name.trim());
      onClose();
    } catch (error) {
      setProblem(error as Error);
      setBusy(false);
    }
  };

  return (
    <form className="fields" onSubmit={submit}>
      <p className="hint">
        A security key or passkey then unlocks your nights on this site. Your browser may ask for it
        twice.
      </p>
      <label>
        Name Of The Security Key
        <input
          required
          maxLength={64}
          value={name}
          onChange={(event) => setName(event.target.value)}
        />
      </label>
      {problem && <Problem error={problem} />}
      <div className="actions">
        <button type="submit" className="primary" disabled={busy}>
          {busy ? "Waiting For The Key…" : "Add"}
        </button>
        <button type="button" onClick={onClose}>
          Cancel
        </button>
      </div>
    </form>
  );
}
