import { useState } from "react";
import { NavLink, Outlet, useLocation } from "react-router";
import { signOut } from "#web/api/auth.ts";
import { getSession } from "#web/api/session.ts";
import { useRequest } from "#web/api/useRequest.ts";
import { formatMoment } from "#web/format.ts";
import type { AccountDetails } from "#web/generated/AccountDetails.ts";
import { SettingsDialog } from "#web/pages/SettingsDialog.tsx";
import { MenuIcon } from "#web/parts/icons.tsx";
import { Logo } from "#web/parts/Logo.tsx";
import { Problem } from "#web/parts/Problem.tsx";

const PAGES = [
  { path: "/nights", name: "Nights" },
  { path: "/trends", name: "Trends" },
  { path: "/search", name: "Search" },
];

/** The header around every page of a signed-in account. */
export function Frame() {
  const [settings, setSettings] = useState(false);
  const [problem, setProblem] = useState<Error | null>(null);
  const { key } = useLocation();
  // Asked again with every page, so that the time next to a page is never older than its nights.
  const account = useRequest<{ data: AccountDetails }>("/v1/account", key);
  const name = getSession().session?.displayName ?? "";

  const leave = () => signOut().catch(setProblem);

  return (
    <>
      <header className="top">
        <NavLink to="/nights" className="brand">
          <Logo />
          Morpheus
        </NavLink>
        <nav className="pages">
          {PAGES.map((page) => (
            <NavLink key={page.path} to={page.path}>
              {page.name}
            </NavLink>
          ))}
        </nav>
        <div className="account">
          <Freshness account={account.data?.data} error={account.error} />
          <span className="avatar" aria-hidden="true">
            {initials(name)}
          </span>
          <span className="name">{name}</span>
          <button type="button" className="square" popoverTarget="menu" aria-label="Menu">
            <MenuIcon />
          </button>
          <div id="menu" className="menu" popover="auto">
            <button
              type="button"
              popoverTarget="menu"
              popoverTargetAction="hide"
              onClick={() => setSettings(true)}
            >
              Settings
            </button>
            <a href="https://github.com/host39/morpheus#readme" target="_blank" rel="noreferrer">
              Help
            </a>
            <hr />
            <button type="button" onClick={leave}>
              Sign Out
            </button>
          </div>
        </div>
      </header>
      {problem && <Problem error={problem} />}
      <main>
        <Outlet />
      </main>
      {settings && (
        <SettingsDialog account={account.data?.data} onClose={() => setSettings(false)} />
      )}
    </>
  );
}

function Freshness(props: { account?: AccountDetails; error: Error | null }) {
  if (props.error) return <span className="freshness broken">Not Up To Date</span>;
  if (!props.account) return null;
  const { syncedAtMs } = props.account;
  if (syncedAtMs === null) return <span className="freshness broken">No Phone Synced Yet</span>;
  return <span className="freshness">Synced {formatMoment(syncedAtMs)}</span>;
}

function initials(name: string): string {
  const words = name.split(/\s+/).filter(Boolean);
  const first = words[0]?.[0] ?? "";
  const last = words.length > 1 ? (words.at(-1)?.[0] ?? "") : "";
  return (first + last).toUpperCase();
}
