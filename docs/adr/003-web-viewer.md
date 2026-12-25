# ADR 003: A Web Viewer Without Rules of Its Own

Status: accepted, 2026-12-22

## Context

Nights should open on a large screen, with the same numbers as on the phone ([#11](https://github.com/host39/morpheus/issues/11)). A phone is bad at tables and at comparing three months, and a browser is bad at recording a night.

## Decision

- **It only shows.** Recording, corrections, the goal and alarms stay on the phone, so there is one place that edits and no conflict with a browser.
- **The server calculates every number** with `packages/domain`. The rules for a whole night and for a trend (`report_night`, `compare_days`) are in that crate, and the phone calls the same two. The web app formats and draws.
- **For an encrypted account the browser calculates.** The server cannot read such an account, so it only delivers the encrypted records. `packages/viewer` is WebAssembly that opens them and runs the same services (`packages/core`, `packages/presenter`) that the server runs, so every page gets the same answers from either side. A test compares the two. The page asks for the key once it is opened, and a sign-in whose password unlocks the account brings it along.
- **Types are generated.** `make contracts` writes `apps/web/src/generated` from the Rust types, and CI fails when they differ.
- **The server delivers it** from its own origin, so there is one address, one certificate and no CORS. A strict content security policy allows nothing from elsewhere, and fonts and icons are part of the build.
- **The browser stores the session and how far the key of an encrypted account has come**, which is a number for each username. With it the page refuses an earlier state of the key. It also keeps a token for each username that names the browser at the next sign-in, so that strangers who guess the password cannot lock it out. It stores nothing else. Nights live in the memory of the open page, and so does the key of an encrypted account, so a reload asks for it again. When the session ends, here, in another tab or on the server, the whole app is replaced by the sign-in.
- **React, plain CSS and SVG.** The charts are few and need gaps, clock times and several rows under one cursor, which a chart library would not make easier.
- **Every chart has its numbers as text** next to it or as a table. A missing value says No Data and is never a zero.

## Consequences

- Without the server there is no web viewer. The phone has all of it offline.
- A new server brings a new web viewer. Both always fit each other.
- A long range costs the server the analysis of each night in it, so ranges have limits.
- For an encrypted account the browser first loads half a megabyte of WebAssembly (compressed), all records, and the recordings of the nights it shows, about 100 kB each.
- The code of the page comes from the server. Someone who controls the server can change that code and get the key of an account that is unlocked there. The phone does not have this weakness, so people who do not trust their server should not unlock in the browser.
