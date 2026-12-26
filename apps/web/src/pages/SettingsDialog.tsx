import { useEffect, useState } from "react";
import { type Device, listDevices, revokeDevice } from "#web/api/auth.ts";
import { exportRecords } from "#web/api/vault.ts";
import { formatDuration, formatMoment } from "#web/format.ts";
import type { AccountDetails } from "#web/generated/AccountDetails.ts";
import { Assistants } from "#web/pages/Assistants.tsx";
import { Encryption } from "#web/pages/Encryption.tsx";
import { Dialog } from "#web/parts/Dialog.tsx";
import { Facts } from "#web/parts/Panel.tsx";
import { Problem } from "#web/parts/Problem.tsx";
import { Tabs } from "#web/parts/Tabs.tsx";

/** The account as this server sees it. Everything about nights and alarms is set on the phone. */
export function SettingsDialog(props: { account?: AccountDetails; onClose: () => void }) {
  return (
    <Dialog title="Settings" onClose={props.onClose}>
      <Tabs
        label="Settings"
        tabs={[
          { name: "General", content: <General account={props.account} /> },
          {
            name: "Devices And Access",
            content: (
              <>
                <Devices />
                <Assistants />
              </>
            ),
          },
          { name: "Data", content: <Export /> },
        ]}
      />
    </Dialog>
  );
}

function General({ account }: { account?: AccountDetails }) {
  return (
    <>
      {account && (
        <Facts
          facts={[
            ["Sleep Goal", formatDuration(account.goalMinutes * 60)],
            ["Last Sync", account.syncedAtMs === null ? "Never" : formatMoment(account.syncedAtMs)],
          ]}
        />
      )}
      <p className="hint">
        This page only shows your nights. Record, edit and delete them on your phone, where you also
        set the goal and the alarms.
      </p>
      <Encryption />
    </>
  );
}

function Devices() {
  const [devices, setDevices] = useState<Device[]>([]);
  const [problem, setProblem] = useState<Error | null>(null);
  const load = () => listDevices().then(setDevices, setProblem);
  // biome-ignore lint/correctness/useExhaustiveDependencies: loads once
  useEffect(() => {
    load();
  }, []);

  const revoke = (id: string) => {
    setProblem(null);
    revokeDevice(id).then(load, setProblem);
  };

  return (
    <section>
      <h3>Signed-In Devices</h3>
      <ul className="devices">
        {devices.map((device) => (
          <li key={device.id}>
            <span>
              {device.current ? "This Browser" : describeDevice(device.userAgent)} · Last Used{" "}
              {formatMoment(Date.parse(device.lastUsedAt))}
            </span>
            {device.current ? (
              <span className="aside">Current</span>
            ) : (
              <button
                type="button"
                aria-label={`Revoke ${describeDevice(device.userAgent)}`}
                onClick={() => revoke(device.id)}
              >
                Revoke
              </button>
            )}
          </li>
        ))}
      </ul>
      {problem && <Problem error={problem} />}
    </section>
  );
}

function describeDevice(userAgent: string): string {
  const phone = /^Dalvik.*Android [^;]+; (.+?)(?: Build\/|\))/.exec(userAgent)?.[1];
  if (phone) return phone;
  const browser = /(Firefox|Edg|OPR|Chrome|Safari)\//.exec(userAgent)?.[1];
  const names: Record<string, string> = { Edg: "Edge", OPR: "Opera" };
  return browser ? `${names[browser] ?? browser} Browser` : "Unknown Device";
}

function Export() {
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState<Error | null>(null);

  const download = async () => {
    setBusy(true);
    setProblem(null);
    try {
      const url = URL.createObjectURL(await exportRecords());
      const link = document.createElement("a");
      link.href = url;
      link.download = "morpheus.ndjson";
      link.click();
      URL.revokeObjectURL(url);
    } catch (error) {
      setProblem(error as Error);
    }
    setBusy(false);
  };

  return (
    <section>
      <h3>Export</h3>
      <p className="hint">
        The export includes nights, readings, alarms, settings and private notes. Keep the file
        somewhere private. Records this browser cannot open stay encrypted.
      </p>
      <button type="button" disabled={busy} onClick={download}>
        {busy ? "Preparing…" : "Download Everything"}
      </button>
      {problem && <Problem error={problem} />}
    </section>
  );
}
