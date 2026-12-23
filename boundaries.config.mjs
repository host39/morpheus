// Which workspace crates must not depend on which others, checked by `scripts/boundaries.mjs`.
// Cargo already limits a crate to what its Cargo.toml lists. These rules keep the wrong entries
// out of it. Dependencies of tests are not checked.
// `only` lists everything a crate may depend on, so a new dependency fails until it is approved.

const FRAMEWORKS = [
	"axum",
	"hyper",
	"rsauth",
	"sqlx",
	"tokio",
	"tower-http",
	"utoipa",
];
const SERVER = [
	"morpheus-api",
	"morpheus-contracts",
	"morpheus-core",
	"morpheus-database",
	"morpheus-logger",
	"morpheus-middleware",
];

/** What the browser calculates with for an encrypted account. */
const SHARED = ["morpheus-contracts", "morpheus-core"];

/** @type {{ forbidden: { name: string, severity: "error" | "warn", comment: string, from: string, to?: string[], only?: string[] }[] }} */
export default {
	forbidden: [
		{
			name: "domain-approved-only",
			severity: "error",
			comment:
				"packages/domain may depend on these crates only. Put IO, frameworks and SDKs behind a port in an adapter crate; only the owner approves a new one (DotMCP domain-driven-design skill)",
			from: "morpheus-domain",
			only: ["schemars", "serde", "ts-rs", "uniffi"],
		},
		{
			name: "core-approved-only",
			severity: "error",
			comment:
				"packages/core may depend on these crates only. Put IO, frameworks and SDKs behind a port in an adapter crate; only the owner approves a new one (DotMCP domain-driven-design skill)",
			from: "morpheus-core",
			only: [
				"async-trait",
				"jiff",
				"morpheus-domain",
				"morpheus-records",
				"serde_json",
				"thiserror",
				"uuid",
			],
		},
		{
			name: "domain-is-pure",
			severity: "error",
			comment:
				"packages/domain runs on every device: no IO, and no other crate of the workspace",
			from: "morpheus-domain",
			to: [...FRAMEWORKS, ...SERVER, "morpheus-client", "morpheus-records"],
		},
		{
			name: "records-are-pure",
			severity: "error",
			comment:
				"packages/records is shared by the phone, the server and the browser: no IO",
			from: "morpheus-records",
			// The encryption of a record comes from rsauth.
			to: [
				...FRAMEWORKS.filter((name) => name !== "rsauth"),
				...SERVER,
				"morpheus-client",
			],
		},
		{
			name: "client-has-ports",
			severity: "error",
			comment:
				"packages/client leaves storage and network to the phone that calls it",
			from: "morpheus-client",
			// The client side of a password sign-in comes from rsauth.
			to: [...FRAMEWORKS.filter((name) => name !== "rsauth"), ...SERVER],
		},
		{
			name: "presenter-is-pure",
			severity: "error",
			comment:
				"packages/presenter is shared by the server and the browser: no IO",
			from: "morpheus-presenter",
			to: [
				...FRAMEWORKS,
				...SERVER.filter((name) => !SHARED.includes(name)),
				"morpheus-client",
			],
		},
		{
			name: "viewer-runs-in-a-browser",
			severity: "error",
			comment:
				"packages/viewer has the reports of the server but none of its IO",
			from: "morpheus-viewer",
			// The client side of encryption comes from rsauth.
			to: [
				...FRAMEWORKS.filter((name) => name !== "rsauth"),
				...SERVER.filter((name) => !SHARED.includes(name)),
				"morpheus-client",
			],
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
			to: [
				"morpheus-api",
				"morpheus-contracts",
				"morpheus-middleware",
				"axum",
				"tower-http",
			],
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
			to: [
				"morpheus-api",
				"morpheus-core",
				"morpheus-database",
				"axum",
				"sqlx",
			],
		},
	],
};
