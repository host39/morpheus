<!-- markdownlint-disable MD033 MD041 -->

<div align="center">

<img src="docs/brand/logo/svg/morpheus-icon.svg" width="88" height="88" alt="" />

# Morpheus

[![Status](https://img.shields.io/badge/status-in_development-blue)](https://github.com/host39/morpheus/issues)
[![Code quality](https://github.com/host39/morpheus/actions/workflows/code-quality.yml/badge.svg)](https://github.com/host39/morpheus/actions/workflows/code-quality.yml)

</div>

Sleep tracking with the phone you already have. Morpheus records movement and light through the night, estimates when and how you slept, and shows how it got there. A Wear OS [watch](docs/watch.md) can add movement on the wrist and heart rate, and vibrate for alarms. It works offline and without Google Play services. Connect it to [your own server](docs/server.md) for a copy that a new phone can restore, to look at your nights in a browser, and to let an [assistant](docs/assistants.md) answer questions about them. With [end-to-end encryption](docs/server.md#end-to-end-encryption), only your own devices can read that copy.

Morpheus is in development and has no release yet. The [idea](docs/product/idea.md) and [requirements](docs/product/requirements.md) say what it will do, and [#20](https://github.com/host39/morpheus/issues/20) has the build order.

## Layout

| Path | What it is |
| --- | --- |
| [`packages/domain`](packages/domain) | Every sleep rule, in plain Rust: epochs, stages, totals, regularity and score ([how they work](docs/sleep-rules.md)) |
| [`packages/bindings`](packages/bindings) | Kotlin bindings of those rules |
| [`packages/replay`](packages/replay) | Command line tool that replays a recorded night and compares it with a reference |
| [`apps/android/app`](apps/android/app) | The Android app: recording, night view, trends and [alarms](docs/alarms.md) |
| [`apps/android/wear`](apps/android/wear) | The [watch app](docs/watch.md) for Wear OS. `link` has the messages between both |
| [`apps/android/sensor-test`](apps/android/sensor-test) | App that records [test nights](docs/sensor-test.md) on real phones |
| [`packages/records`](packages/records) | What phones and the server exchange, and [how changes merge](docs/sync.md) |
| [`packages/client`](packages/client) | Sign-in and sync on the side of the phone |
| [`apps/api`](apps/api) | The optional [server](docs/server.md). Its services are in `packages/core`, its queries in `packages/database`, its JSON in `packages/contracts` and `packages/presenter` |
| [`apps/web`](apps/web) | The [web viewer](docs/adr/003-web-viewer.md), which the server delivers |
| [`packages/viewer`](packages/viewer) | The part of the web viewer that opens an encrypted account and calculates in the browser |
| [`deploy`](deploy) | Compose file for your own server |
| [`docs`](docs) | Product documents, rules and decisions ([stack](docs/adr/001-stack.md), [server](docs/adr/002-server.md), [web viewer](docs/adr/003-web-viewer.md), [watch](docs/adr/004-watch.md)) |

## Design

The [Morpheus UI Designs page](https://claude.ai/artifact/UVjPedGBUkFFc52NDRVKpW) covers the web viewer, Android and Wear OS. Version 2 (dark) and Light Mode are the ones to build from. The page is private to its owner, so [#30](https://github.com/host39/morpheus/issues/30) shows every screen with the UI guide.

Logos, icons, colors and usage rules are in [docs/brand](docs/brand/README.md).

## Development

You need stable Rust, Node.js 22 and pnpm, and once `make tools` for the WebAssembly of the web viewer. `make check` formats, lints and tests everything, and `make help` lists the other targets.

For the server, `make setup` starts PostgreSQL in Docker and writes local settings, `make server` runs it with its API documentation at <http://localhost:3000/ui>, and `make test-server` runs the tests that need the database.

For the web viewer, run `make wasm` once and `pnpm dev` in `apps/web` next to `AUTH_PUBLIC_URL=http://localhost:4000 make server` and open <http://localhost:4000>. `pnpm demo` creates the account `demo` with a month of made-up nights, and `packages/client/examples/encrypt.rs` turns on its encryption. `make contracts` regenerates its types after a change to the JSON of the server. `make web` builds it, `make server` then delivers it too, and `make test-web` tests that in Chrome.

The Android apps also need Java 21, the Android SDK with its NDK (`ANDROID_NDK_HOME`), and the Rust targets `aarch64-linux-android`, `armv7-linux-androideabi` and `x86_64-linux-android`. `make android` builds the apps, `make android-test` tests those of the phone on an emulator, and `make watch-test` the one of the watch on a Wear OS emulator. The sync tests there need `make server` on the same computer, and `adb` in the path to reach it. Every [Android workflow run](https://github.com/host39/morpheus/actions/workflows/android.yml) keeps installable debug builds and screenshots.

## License

[PolyForm Noncommercial License 1.0.0](./LICENSE). Noncommercial use, changes, and redistribution are allowed as long as the license terms and the `Required Notice` line travel with the code. Commercial use needs a separate license from the copyright holder.

The sound model YAMNet in the Android app keeps its [Apache 2.0 license](apps/android/app/src/main/assets/yamnet-license.txt).

The Morpheus™ name and logo are trademarks of this project and are not covered by the license. See [TRADEMARKS.md](TRADEMARKS.md) before using them anywhere else.
