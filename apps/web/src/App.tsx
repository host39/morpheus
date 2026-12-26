import { useEffect, useSyncExternalStore } from "react";
import { createBrowserRouter, Navigate, RouterProvider } from "react-router";
import { signOut } from "#web/api/auth.ts";
import { getSession, subscribeSession } from "#web/api/session.ts";
import { checkVault, getVault, subscribeVault } from "#web/api/vault.ts";
import { NightPage } from "#web/pages/NightPage.tsx";
import { NightsPage } from "#web/pages/NightsPage.tsx";
import { SearchPage } from "#web/pages/SearchPage.tsx";
import { SignInPage } from "#web/pages/SignInPage.tsx";
import { TrendsPage } from "#web/pages/TrendsPage.tsx";
import { UnlockPage } from "#web/pages/UnlockPage.tsx";
import { Frame } from "#web/parts/Frame.tsx";
import { Loading } from "#web/parts/Page.tsx";
import { Problem } from "#web/parts/Problem.tsx";

const router = createBrowserRouter([
  {
    element: <Frame />,
    children: [
      { path: "/nights", element: <NightsPage /> },
      { path: "/nights/:id", element: <NightPage /> },
      { path: "/trends", element: <TrendsPage /> },
      { path: "/search", element: <SearchPage /> },
      { path: "*", element: <Navigate to="/nights" replace /> },
    ],
  },
]);

/**
 * Without a session nothing but the sign-in exists, so an ended one takes all nights with it. The
 * same goes for an encrypted account until it is unlocked.
 */
export function App() {
  const { session, ended } = useSyncExternalStore(subscribeSession, getSession);
  const vault = useSyncExternalStore(subscribeVault, getVault);
  const token = session?.token;
  useEffect(() => {
    if (token) checkVault();
  }, [token]);
  if (!session) return <SignInPage ended={ended} keyProblem={vault.error} />;
  if (vault.token !== token || vault.lock === "unknown") {
    return (
      <main className="sign-in">
        {vault.error ? (
          <>
            <Problem error={vault.error} />
            <button type="button" onClick={() => checkVault()}>
              Try Again
            </button>
            <button type="button" onClick={() => signOut().catch(() => undefined)}>
              Sign Out
            </button>
          </>
        ) : (
          <Loading />
        )}
      </main>
    );
  }
  if (vault.lock === "locked") return <UnlockPage />;
  return <RouterProvider router={router} key={`${token} ${vault.lock}`} />;
}
