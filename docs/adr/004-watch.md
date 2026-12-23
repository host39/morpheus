# ADR 004: A Watch App That Talks Bluetooth to the Phone

Status: accepted, 2026-12-23

## Context

The wrist gives better movement than a mattress, and a heart rate. The usual way to connect a Wear OS app is the Data Layer of Google Play services, which Morpheus does not use ([ADR 001](001-stack.md)). An alarm must not depend on a watch that can be flat or out of reach.

## Decision

- **Classic Bluetooth.** The phone offers an RFCOMM service and the watch connects to it. Android encrypts the link with the keys of the pairing, and the phone turns away every device but the chosen one. Bluetooth Low Energy would need a protocol of our own for large messages and saves little for one batch a minute.
- **Messages in the module `link`**, as JSON behind their length. Apart from readings and answers to alarms, a message says how things are and not what changed. Whatever was lost is repaired by the next one, and a new connection just starts with all of them.
- **The phone is in charge.** It owns the night, the alarms and the storage. The watch records on its own, keeps everything until the phone has it, and asks for changes. The server never sees a watch, only a recording with more fields.
- **No sleep rule on the watch.** It uses the same `Recorder` of `packages/domain` for its epochs, and the phone analyzes them.
- **Readings stay apart.** Epochs of the watch are in their own table and are joined when a night is read. A late or repeated batch never changes what the phone measured.
- **Companion device presence** lets Android start the phone app when the watch is near. It is part of Android and needs no permission for the location.

## Consequences

- Both apps have to be installed and updated separately, and both close the link when the versions differ.
- Bluetooth between real devices cannot be tested on emulators. The tests put pipes in its place.
- The phone app shows a watch as absent instead of guessing what it does.
