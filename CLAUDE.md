# CLAUDE.md

Before starting a substantial task, check the current [DotMCP development working agreement](https://github.com/atb00ker/dotmcp/blob/main/development/CLAUDE.md) and its linked rules and skills on the default branch. Follow the guidance relevant to the task alongside the user’s latest instructions and this repository’s instructions. If DotMCP is unavailable, use the owner’s reviewed brief and local guidance, and report the access limitation.

Morpheus is a sleep tracker: a native Android app, with a self-hosted server and a web viewer to follow. [README.md](README.md) maps the repository, [ADR 001](docs/adr/001-stack.md) explains the stack and where it leaves the shared template, and [#20](https://github.com/host39/morpheus/issues/20) has the build order.

## Rules

- Sleep rules live in `packages/domain` and nowhere else. The clients call them and never repeat them. The crate does no IO, takes times as arguments and uses only exactly defined arithmetic (no `sin`, `exp` or `pow`).
- Unknown is `None`, never zero. A gap is never sleep, and a covered light sensor is never dark.
- A change that gives another result for the same recording raises `ANALYSIS_VERSION`, `MOVEMENT_VERSION`, `SOUND_VERSION` or `SCORE_VERSION` and updates [docs/sleep-rules.md](docs/sleep-rules.md) in the same pull request.
- Stages are always shown as estimates. No apnea or other medical claims.
- No Google Play services, analytics, tracking or crash reporting. Audio is never stored or sent by default.
- Rust uses `crate::` paths (no `super::` outside test modules).
- No backward compatibility before `1.0.0`: delete old code instead of supporting it.

## Checks

Android changes: `make android`, and `make android-test` with an emulator. The Android workflow runs both and keeps screenshots of every screen: look at them after a change to the interface.

`make check` before every push. For Markdown run `npx markdownlint-cli@0.48.0 "**/*.md" --ignore target`. After a dependency change run `make audit`.
