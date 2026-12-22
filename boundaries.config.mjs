// Which workspace crates must not depend on which others, checked by `scripts/boundaries.mjs`.
// Cargo already limits a crate to what its Cargo.toml lists. These rules keep the wrong entries
// out of it. Dependencies of tests are not checked.

const FRAMEWORKS = ["axum", "hyper", "rsauth", "sqlx", "tokio", "tower-http", "utoipa"];
const SERVER = [
  "morpheus-api",
  "morpheus-contracts",
  "morpheus-core",
  "morpheus-database",
  "morpheus-logger",
  "morpheus-middleware",
];

/** @type {{ forbidden: { name: string, severity: "error" | "warn", comment: string, from: string, to: string[] }[] }} */
export default {
  forbidden: [
    {
      name: "domain-is-pure",
      severity: "error",
      comment: "packages/domain runs on every device: no IO, and no other crate of the workspace",
      from: "morpheus-domain",
      to: [...FRAMEWORKS, ...SERVER, "morpheus-client", "morpheus-records"],
    },
    {
      name: "records-are-pure",
      severity: "error",
      comment: "packages/records is shared by the phone, the server and the browser: no IO",
      from: "morpheus-records",
      // The encryption of a record comes from rsauth.
      to: [...FRAMEWORKS.filter((name) => name !== "rsauth"), ...SERVER, "morpheus-client"],
    },
    {
      name: "client-has-ports",
      severity: "error",
      comment: "packages/client leaves storage and network to the phone that calls it",
      from: "morpheus-client",
      // The client side of a password sign-in comes from rsauth.
      to: [...FRAMEWORKS.filter((name) => name !== "rsauth"), ...SERVER],
    },
    {
      name: "core-no-infrastructure",
      severity: "error",
      comment: "packages/core knows neither HTTP nor the database",
      from: "morpheus-core",
      to: [...FRAMEWORKS, ...SERVER.filter((name) => name !== "morpheus-core")],
    },
    {
      name: "database-no-http",
      severity: "error",
      comment: "packages/database must not depend on the app or on HTTP",
      from: "morpheus-database",
      to: ["morpheus-api", "morpheus-contracts", "morpheus-middleware", "axum", "tower-http"],
    },
    {
      name: "middleware-no-database",
      severity: "error",
      comment: "packages/middleware must not depend on the database",
      from: "morpheus-middleware",
      to: ["morpheus-api", "morpheus-database", "sqlx"],
    },
    {
      name: "contracts-no-infrastructure",
      severity: "error",
      comment: "packages/contracts describes JSON and nothing else",
      from: "morpheus-contracts",
      to: ["morpheus-api", "morpheus-core", "morpheus-database", "axum", "sqlx"],
    },
  ],
};
