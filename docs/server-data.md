# Data on the Server

What the optional Morpheus server stores, field by field, and what [end-to-end encryption](server.md#end-to-end-encryption) covers. This page follows the schema and the code as of December 2026. Accounts, sessions and keys are in [RSAuth's page](https://github.com/atb00ker/rsauth/blob/main/docs/server-data.md).

Without a server everything stays on the phone. Sound is never recorded into the data: the phone turns it into levels and kinds of events. Encryption is a switch for the whole account and off by default.

## Fields

Everything is in PostgreSQL. `records` has one row for each thing, and `histories` has the position of each account.

| Kind | Fields in `body` | Encryption off | Encryption on |
| --- | --- | --- | --- |
| Night | Start, end, time zone, nap, source, corrections, rating, tags (such as alcohol, caffeine, stress, illness), note | Readable | Encrypted |
| Recording | Movement of the phone and the wrist, heart rate, light and noise for each 30 seconds, sound events, versions of the rules | Readable | Encrypted |
| Alarm | Time, days, label, smart window, snooze, challenge, barcode, checks, vibration | Readable | Encrypted |
| Ring | Alarm, planned and real time, end, snoozes, checks, outcome | Readable | Encrypted |
| Settings | Goal, graphs, lullaby, suggestions, listening | Readable | Encrypted |

These are data about health. An operator without a reason to read them should ask people to turn encryption on.

## Fields That Are Never Encrypted

| Field | Why the server needs it | What it tells |
| --- | --- | --- |
| `user_id`, `kind`, `id` | Finds and checks records | How many nights, alarms and rings there are. A recording has the id of its night |
| `revision`, `stored_at`, `synced_at` | Sync sends what changed | When the phone sends. A night often arrives soon after its end, which hints at when somebody woke up |
| `day` | Reports for a range of days | Only without encryption. It is empty for a sealed record |
| `kid`, size | Refuses content under a replaced key | Size in steps of 256 bytes. A longer night has a longer recording |

## Where End-to-End Encryption Does Not Apply

| Case | What happens |
| --- | --- |
| Reports, search and trends from the server | Refused for an encrypted account. The web viewer calculates them after unlocking |
| [Assistants](assistants.md) through `/mcp` | Refused for an encrypted account. Otherwise the assistant and its company read what it asks for. Notes are never given out |
| Sign-in and administration | The server does these before anybody unlocks |

## Leftovers and Copies

- Turning encryption on replaces the readable rows. Backups, write-ahead logs and unused space in PostgreSQL from before stay readable until they expire. [Sync](sync.md#encryption) says so too.
- The request log has the method, path, status and duration of each request, never a body or query.

## Differences From the Design

None found.
