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
- **Assistants use the same server.** `/mcp` in `apps/api` offers a few read-only tools over the report service, because the numbers are calculated there anyway. It speaks MCP through the official Rust SDK, keeps no sessions, and accepts nothing but an access token of RSAuth that a person made for it. [Assistants](../assistants.md) has the details.
- **The rest follows the shared template:** `apps/api` (axum), `packages/core` (services and ports), `packages/database` (sqlx), `packages/middleware`, `packages/logger` and `packages/contracts`. Sign-in, sessions and roles come from [RSAuth](https://github.com/atb00ker/rsauth).

## Left Out for Now

- **OAuth for assistants.** An access token works with every client that can send a header. Signing in from a website needs an authorization server, which is worth it once somebody needs it.
- **End-to-end encryption.** The server reads the nights, because it calculates estimates and answers an assistant. It is meant to run on hardware the user trusts, with an encrypted disk.

## Consequences

- An app that is newer than its server can be refused. Update the server first.
- Two devices that edit the same night offline need a person to choose once.
- A cleared or restored server starts another history. Every device then compares all of its records again, which costs one large sync and loses nothing.
