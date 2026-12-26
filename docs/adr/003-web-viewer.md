# ADR 003: A Web Viewer Without Rules of Its Own

Status: accepted, 2026-12-22

## Context

Nights should open on a large screen, with the same numbers as on the phone ([#11](https://github.com/host39/morpheus/issues/11)). A phone is bad at tables and at comparing three months, and a browser is bad at recording a night.

## Decision

- **It only shows.** Recording, corrections, the goal and alarms stay on the phone, so there is one place that edits and no conflict with a browser.
- **The browser calculates every report.** It fetches encrypted records, opens them with an authorized key, and runs the shared report service in WebAssembly. Both access settings use the same path. The signed-in page URLs stay the same.
- **Types are generated.** `make contracts` writes `apps/web/src/generated` from the Rust types, and CI fails when they differ.
- **The server delivers it** from its own origin, so there is one address, one certificate and no CORS. A strict content security policy allows nothing from elsewhere, and fonts and icons are part of the build.
- **The browser stays unlocked during the session.** The RSAuth kept-key module wraps the data key under a non-exportable WebCrypto key in IndexedDB. Sign-out, session-ending 401, and startup without a session clear the kept key. The browser also remembers the checked account so that an earlier vault state is refused. Nights stay in page memory.
- **React, plain CSS and SVG.** The charts are few and need gaps, clock times and several rows under one cursor, which a chart library would not make easier.
- **Every chart has its numbers as text** next to it or as a table. A missing value says No Data and is never a zero.

## Consequences

- Without the server there is no web viewer. The phone has all of it offline.
- A new server brings a new web viewer. Both always fit each other.
- A long range costs the browser the analysis of each night in it, so ranges have limits.
- The browser loads WebAssembly, record metadata, and the recordings needed for the report.
- The code of the page comes from the server. Someone who controls the server can change that code and get the key of an account that is unlocked there. The phone does not have this weakness, so people who do not trust their server should not unlock in the browser.
