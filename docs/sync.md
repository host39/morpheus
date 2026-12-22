# Sync

How a device and the server exchange records. [ADR 002](adr/002-server.md) has the reasons, and [`packages/records`](../packages/records) the exact fields and limits.

## Records

| Kind | Id | Body |
| --- | --- | --- |
| `night` | Made on the phone | One finished night or nap: start, end, time zone, source, corrections, rating, tags and note |
| `recording` | The id of its night | Sensor readings in epochs of 30 seconds, events, sounds, and the versions of the formulas behind them. It never changes |
| `alarm` | Made on the phone | The schedule of one alarm with its snooze, smart wake and wake-up task. Whether it is on stays on each phone |
| `ring` | Made on the phone | One time an alarm went off, once it is over |
| `settings` | All zeros | The sleep goal, graphs, lullaby and switches. An account has one |

- Names are camelCase and say their unit: `startedAtMs` is UTC in milliseconds, `goalMinutes` are minutes. Times inside a night are milliseconds since its start, so a clock change cannot stretch it.
- `null` means unknown. Levels of movement are in m/s² without gravity, light in lux, and noise in dB below the loudest sound the microphone can report.
- Audio is never part of a record. A sound file that the user picked for an alarm or a lullaby stays on that phone.

## One Exchange

`POST /api/v1/sync` sends the changes of a device and answers with those of the others. All of it happens or none.

```json
{
  "cursor": "5f0c…e1.41",
  "changes": [
    { "kind": "night", "id": "0b0e7f6e-6c1d-4c57-9d5e-4b7f6c1f2a01", "base": 17, "body": { "…": "…" } },
    { "kind": "alarm", "id": "0b0e7f6e-6c1d-4c57-9d5e-4b7f6c1f2a03", "base": 20, "body": null }
  ]
}
```

- `base` is the revision that the device changed, or `null` for a record that it never exchanged. A `body` of `null` deletes the record.
- `accepted` lists the new revision of each change that was taken. Keep it as the next `base`.
- `changes` has what other devices did since the cursor, at most 100 records. Sync again while `more` is true.
- Store `cursor` after everything in the answer is stored.

At most 500 changes and 16 MiB go into one request.

## Rules

1. A change that says what the server already holds is taken and changes nothing. A device can repeat an upload whose answer got lost.
2. Otherwise the change is taken only if `base` is the current revision. If not, `conflicts` has the current record. The device shows both, and sends the choice with that revision as `base`.
3. A deleted record stays as a marker without a body, so every device deletes it too. An old copy on another device is a conflict and cannot bring it back by itself.
4. Deleting a night also deletes its recording. Readings that arrive for a deleted night are a conflict and are not stored.
5. A cursor belongs to one history. After an account was cleared or a server restored, the answer is `409` with `CURSOR_UNKNOWN` and nothing is stored. The device then forgets its cursor and revisions and sends all of its records with `base` `null`. By rule 1 only real differences need a decision.

## On the Phone

[`packages/client`](../packages/client) has these rules, and its tests run them with simulated phones against the real server.

- **What changed** is found by comparing every record with what the server got last. An app that is stopped in the middle of an upload has nothing to clean up.
- **When.** A change uploads within moments if there is a network, and later if not. The phone also looks for changes of other devices every six hours and when the app opens.
- **Conflicts** wait in the settings, where the user keeps one of both versions. Everything else goes on meanwhile. Readings follow the decision about their night.
- **Alarms.** An alarm that is new on a phone is off until the user turns it on there, so two phones do not both ring. Another device can change an alarm that is on, but deleting it asks first. An alarm that goes off does not change until it is over.
- **Settings** that were never touched give way to those of the account.
- **Accounts.** The data on the phone joins the first account. Another account gets files of its own, and only the alarms of the account in use ring. Signing out keeps everything on the phone.
- **A record that breaks a limit** stays on the phone, counts as waiting, and holds up nothing else.

The connection has to be encrypted. The app accepts certificates from an authority that you installed on the phone yourself.

## Reading

| Request | Answer |
| --- | --- |
| `GET /api/v1/account` | The sleep goal, the tags in use and when a phone last synced |
| `GET /api/v1/nights?from=2026-12-01&to=2026-12-31` | Nights and naps of up to 400 days with their estimate and alarms. A night belongs to its evening |
| `GET /api/v1/nights/search?text=storm&tag=travel` | The latest 100 nights with these words in the note, this tag, or both |
| `GET /api/v1/nights/{id}` | One night with everything the current rules say about it: stages, totals, score, readings, sounds and alarms |
| `GET /api/v1/trends?from=2026-12-01&to=2026-12-31` | Up to 200 days side by side, compared with as many before them. `tag` limits the averages |
| `GET /api/v1/recordings/{id}` | The readings of one night as the phone sent them |
| `GET /api/v1/export` | Everything in the account, one change per line. Sending the lines to `/api/v1/sync` of any account restores them |
| `DELETE /api/v1/records` | Deletes every record of the account at once |

Every request needs the session of an account and only reaches its own records. With `make server` running, `http://localhost:3000/ui` lists all routes, including those for accounts.
