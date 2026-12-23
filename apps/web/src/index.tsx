import { UpdateNotice } from "#web/parts/UpdateNotice.tsx";
import { startPwa } from "#web/pwa/release.ts";
import "@fontsource-variable/inter/index.css";
import "@fontsource-variable/nunito/index.css";
import "#web/styles/base.css";
import "#web/styles/parts.css";
import "#web/styles/charts.css";
import { createRoot } from "react-dom/client";
import { App } from "#web/App.tsx";

const root = document.getElementById("root");
if (root)
  createRoot(root).render(
    <>
      <App />
      <UpdateNotice />
    </>,
  );

startPwa();
