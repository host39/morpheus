# ADR 002: A Server That Copies and Merges Records

Status: accepted, 2026-12-22

## Context

A phone can break, get lost or be replaced, and nights should also open in a browser. The phone still has to record, analyze and ring without any network, so a server can only ever hold a copy.

## Decision

- **The phone is the source.** It works without an account. A server keeps a copy, merges the changes of several devices, and answers questions about nights. Nothing on the phone waits for it, least of all an alarm.
- **One table of records.** Nights, recordings, alarms, rings and settings are records with an id made on the device, a revision and a JSON body. A new field needs no migration. [Sync](../sync.md) describes the protocol.
- **`packages/records` defines the bodies and the merge rule** in plain Rust, without IO. The server uses it directly and the phone through the same bindings as the sleep rules, so both sides read and refuse the same things. An unknown field is refused, because dropping it would lose what a newer app wrote.
- **`packages/client` has the side of the phone** in Rust too: sign-in, what to send, what to store and what to ask. The app brings its storage and its network as two small interfaces. Simulated phones test every rule against the real server, without an emulator.
- **Observations and corrections are separate records.** A recording never changes. What the user adds lives in the night. Editing a note does not send eight hours of readings again.
- **Estimates are not stored.** The server calculates them with `packages/domain` for each request, with the version of the rules in the answer. They always match the phone with the same version.
- **The user decides conflicts.** A change names the revision it is based on. When another device was first, the server refuses it and shows what it holds. No clock of a phone decides which edit wins.
- **An account can be encrypted end to end.** It is a switch for the whole account, off by default. With it on, the phone encrypts every record before it sends it, and the server keeps a copy that it cannot read. The keys, the ways to unlock and the format come from RSAuth ([ADR 007](https://github.com/atb00ker/rsauth/blob/main/docs/adr/007-e2ee-vault.md), [ADR 023](https://github.com/atb00ker/rsauth/blob/main/docs/adr/023-shared-record-encryption.md)), and nothing here is cryptography of its own. The merge rule only needs ids, kinds and revisions, so it stays the same. The server refuses a plain record from an encrypted account. Encryption ends only when a person says so on each phone, never because the server says so. [Sync](../sync.md#encryption) has the details.
- **Assistants use the same server.** `/mcp` in `apps/api` offers a few read-only tools over the report service, because the numbers are calculated there anyway. It speaks MCP through the official Rust SDK, keeps no sessions, and accepts nothing but an access token of RSAuth that a person made for it. [Assistants](../assistants.md) has the details.
- **The rest follows the shared template:** `apps/api` (axum), `packages/core` (services and ports), `packages/database` (sqlx), `packages/middleware`, `packages/logger` and `packages/contracts`. Sign-in, sessions and roles come from [RSAuth](https://github.com/atb00ker/rsauth).

## Left Out for Now

- **OAuth for assistants.** An access token works with every client that can send a header. Signing in from a website needs an authorization server, which is worth it once somebody needs it.

## Consequences

- Without encryption, the server reads the nights. It is then meant to run on hardware the user trusts, with an encrypted disk.
- With encryption, the server calculates nothing. The browser does it ([ADR 003](003-web-viewer.md)), and an assistant gets no answers. Losing every way to unlock loses the copy on the server, so a recovery key is required.
- An app that is newer than its server can be refused. Update the server first.
- Two devices that edit the same night offline need a person to choose once.
- A cleared or restored server starts another history. Every device then compares all of its records again, which costs one large sync and loses nothing.
