import { useSyncExternalStore } from "react";
import { createBrowserRouter, Navigate, RouterProvider } from "react-router";
import { getSession, subscribeSession } from "#web/api/session.ts";
import { NightPage } from "#web/pages/NightPage.tsx";
import { NightsPage } from "#web/pages/NightsPage.tsx";
import { SearchPage } from "#web/pages/SearchPage.tsx";
import { SignInPage } from "#web/pages/SignInPage.tsx";
import { TrendsPage } from "#web/pages/TrendsPage.tsx";
import { Frame } from "#web/parts/Frame.tsx";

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

/** Without a session nothing but the sign-in exists, so an ended one takes all nights with it. */
export function App() {
  const { session, ended } = useSyncExternalStore(subscribeSession, getSession);
  if (!session) return <SignInPage ended={ended} />;
  return <RouterProvider router={router} key={session.token} />;
}
