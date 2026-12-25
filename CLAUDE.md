# CLAUDE.md

Before starting a substantial task, check the current [DotMCP development working agreement](https://github.com/atb00ker/dotmcp/blob/main/development/CLAUDE.md) and its linked rules and skills on the default branch. Follow the guidance relevant to the task alongside the user’s latest instructions and this repository’s instructions. If DotMCP is unavailable, use the owner’s reviewed brief and local guidance, and report the access limitation.

Morpheus is a sleep tracker: a native Android app, with a self-hosted server and a web viewer. [README.md](README.md) maps the repository, [ADR 001](docs/adr/001-stack.md) explains the stack and where it leaves the shared template, [ADR 002](docs/adr/002-server.md) the server, [ADR 003](docs/adr/003-web-viewer.md) the web viewer, [ADR 004](docs/adr/004-watch.md) the watch, and [#20](https://github.com/host39/morpheus/issues/20) has the build order.

## Rules

- Sleep rules live in `packages/domain` and nowhere else. The clients call them and never repeat them. The crate does no IO, takes times as arguments and uses only exactly defined arithmetic (no `sin`, `exp` or `pow`).
- Unknown is `None`, never zero. A gap is never sleep, and a covered light sensor is never dark.
- A change that gives another result for the same recording raises `ANALYSIS_VERSION`, `MOVEMENT_VERSION`, `SOUND_VERSION` or `SCORE_VERSION` and updates [docs/sleep-rules.md](docs/sleep-rules.md) in the same pull request.
- What a phone and the server exchange lives in `packages/records`, with [docs/sync.md](docs/sync.md) in step. What the phone sends, stores and asks is decided in `packages/client`, and Kotlin only brings storage and network. The server never logs a record, and nothing on the phone waits for the server.
- `packages/core` has the services and ports, `packages/database` their sqlx side, and `apps/api` wires them. Handlers hold no rules. Sign-in comes from RSAuth and is never written here. `node scripts/boundaries.mjs` checks the layers.
- The phone owns nights and alarms, and the watch only records, asks and vibrates. What both exchange lives in `apps/android/link`, with [docs/watch.md](docs/watch.md) in step. The phone sounds whenever it does not know that the watch vibrates.
- An encrypted account is unreadable to the server. Records are encrypted and opened with `Content` in `packages/records` and the keys of RSAuth, never with cryptography written here. A device without the key sends nothing, and the server refuses plain records of such an account. On each device encryption ends only when its user says so there, and that wish is never stored.
- `apps/web` only shows what the server calculated, or for an encrypted account `packages/viewer`, which runs the same services in the browser. Numbers come from `packages/domain` through `packages/contracts`, and `make contracts` regenerates `src/generated` after a change there. Nights and keys are never stored in the browser: the service worker saves only the files of the build ([docs/pwa.md](docs/pwa.md)).
- An assistant only reads, through `apps/api/src/mcp`: no tool writes, private notes never leave, and every value names its unit. [docs/assistants.md](docs/assistants.md) stays in step.
- Stages are always shown as estimates. No apnea or other medical claims.
- No Google Play services, analytics, tracking or crash reporting. Audio is never stored or sent by default.
- Rust uses `crate::` paths (no `super::` outside test modules).
- No backward compatibility before `1.0.0`: delete old code instead of supporting it.
- Dependency updates do not wait before `1.0.0`. The change that sets that version turns the wait back on, as the [DotMCP dependency updates skill](https://github.com/atb00ker/dotmcp/blob/main/development/skills/dependency-updates/SKILL.md) describes.

## Checks

Android changes: `make android`, and `make android-test` and `make watch-test` with an emulator. The Android workflow runs both and keeps screenshots of every screen: look at them after a change to the interface.

`make tools` once, `make check` before every push, and `make test-server` after a change to the server (its database starts with `make setup`). After a change to the web viewer, `make web` and `make test-web` with `make server` running, and look at it in light, dark and phone size. For Markdown run `npx markdownlint-cli@0.48.0 "**/*.md" --ignore target --ignore apps/web/node_modules`. After a dependency change run `make audit`.
