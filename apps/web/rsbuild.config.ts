import { defineConfig } from "@rsbuild/core";
import { pluginReact } from "@rsbuild/plugin-react";

const brand = "../../docs/brand/icons";

export default defineConfig({
  plugins: [pluginReact()],
  html: {
    title: "Morpheus",
    template: "./src/index.html",
    favicon: `${brand}/favicon.svg`,
    appIcon: {
      name: "Morpheus",
      icons: [
        { src: `${brand}/android-chrome-192.png`, size: 192 },
        { src: `${brand}/android-chrome-512.png`, size: 512 },
        { src: `${brand}/apple-touch-icon-180.png`, size: 180, target: "apple-touch-icon" },
      ],
    },
    meta: { "color-scheme": "light dark", referrer: "no-referrer", robots: "noindex" },
  },
  // The server allows scripts from files only (`apps/api/src/routes/web.rs`).
  output: { inlineScripts: false, dataUriLimit: 0 },
  server: {
    port: 4000,
    proxy: { "/api": process.env.API_URL ?? "http://localhost:3000" },
  },
});
