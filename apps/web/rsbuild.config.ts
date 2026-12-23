import { defineConfig } from "@rsbuild/core";
import { pluginReact } from "@rsbuild/plugin-react";
import { pluginPwa } from "#pwa";

const brand = "../../docs/brand/icons";

export default defineConfig({
  plugins: [pluginReact(), pluginPwa({ serverPaths: ["/api", "/health", "/.well-known"] })],
  html: {
    title: "Morpheus",
    template: "./src/index.html",
    favicon: `${brand}/favicon.svg`,
    appIcon: {
      icons: [{ src: `${brand}/apple-touch-icon-180.png`, size: 180, target: "apple-touch-icon" }],
    },
    tags: [{ tag: "link", attrs: { rel: "manifest", href: "/manifest.webmanifest" } }],
    meta: {
      "color-scheme": "light dark",
      "theme-color-light": {
        name: "theme-color",
        content: "#f4f3f8",
        media: "(prefers-color-scheme: light)",
      },
      "theme-color-dark": {
        name: "theme-color",
        content: "#0f1220",
        media: "(prefers-color-scheme: dark)",
      },
      referrer: "no-referrer",
      robots: "noindex",
    },
  },
  // The server allows scripts from files only (`apps/api/src/routes/web.rs`).
  output: { inlineScripts: false, dataUriLimit: 0 },
  server: {
    port: 4000,
    proxy: { "/api": process.env.API_URL ?? "http://localhost:3000" },
  },
});
