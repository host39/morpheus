# ADR 001: One Rust Crate for the Sleep Rules, Native Android Around It

Status: accepted, 2026-12-22

## Context

The same night has to show the same stages, totals and score on the phone, the server and the web. Recording has to survive a full night with the screen off, and alarms have to ring from a locked phone. Both need Android services, sensors and wake locks.

## Decision

- **`packages/domain`** holds every sleep rule in plain Rust. It does no IO and reads no clock. It uses only arithmetic that IEEE 754 defines exactly (no `sin`, `exp` or `pow`), so every platform computes the same bits.
- **`packages/bindings`** exposes that crate to Kotlin with [UniFFI](https://mozilla.github.io/uniffi-rs/). The Kotlin code is generated in the build and not committed.
- **The Android app is native Kotlin** with Jetpack Compose. The shared template wraps a web app in a Tauri shell. That does not fit here, because the recorder, alarms and lock screen are the product and would all be native plugins behind the shell.
- **Inside the app**, each package has one job: `night` stores nights, `recording` records them, `report` applies the rules to a stored night, and `ui` shows the result. The `recorder` module reads the sensors for both the app and the sensor test. Only epochs are stored. Everything shown is calculated from them on demand, so a changed rule or correction needs no migration.
- **Sounds are judged on the phone** by [YAMNet](https://github.com/tensorflow/models/tree/master/research/audioset/yamnet), a model of 4 MB under the Apache 2.0 license that runs with LiteRT and without Google Play services. The app only asks for its scores, and the domain crate decides what they mean.
- **The server and the web viewer** follow the shared template (axum, sqlx, React). [ADR 002](002-server.md) describes the server and [ADR 003](003-web-viewer.md) the viewer. The server calculates with the domain crate, and the web app shows its answers.
- **No Google Play services** or other proprietary dependencies.

## Consequences

- A rule is written and tested once. Changing one raises `ANALYSIS_VERSION`, and stored results are calculated again from the recording.
- An Android build needs the Rust toolchain and the NDK.
- Raw samples are discarded after a night, so a better movement formula applies to new nights only (`MOVEMENT_VERSION`). The same holds for sound (`SOUND_VERSION`). Optional [sound clips](../sleep-rules.md#sounds) preserve only a qualifying window for playback. The sensor test app keeps them for research.
