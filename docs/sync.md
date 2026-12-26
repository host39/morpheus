# Sync

How a device and the server exchange records. [ADR 002](adr/002-server.md) has the reasons, and [`packages/records`](../packages/records) the exact fields and limits.

## Records

| Kind | Id | Body |
| --- | --- | --- |
| `night` | Made on the phone | One finished night or nap: start, end, time zone, source, corrections, rating, tags and note |
| `recording` | The id of its night | Sensor readings of the phone and the watch in epochs of 30 seconds, events, sounds, and the versions of the formulas behind them. It never changes |
| `alarm` | Made on the phone | The schedule of one alarm with its snooze, smart wake and wake-up task. Whether it is on stays on each phone |
| `ring` | Made on the phone | One time an alarm went off, once it is over |
| `settings` | All zeros | The sleep goal, graphs, lullaby and switches. An account has one |

- Names are camelCase and say their unit: `startedAtMs` is UTC in milliseconds, `goalMinutes` are minutes. Times inside a night are milliseconds since its start, so a clock change cannot stretch it.
- `null` means unknown. Levels of movement are in m/s² without gravity, light in lux, heart rate in beats per minute, and noise in dB below the loudest sound the microphone can report.
- Audio is never part of a record. Both [sound clips](sleep-rules.md#sounds) and the separate choice to save them stay in private phone storage excluded from backup, sync and export. A sound file that the user picked for an alarm or a lullaby stays on that phone.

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

At most 500 changes and 16 MiB go into one request, and it may take ten minutes. The server checks the session again once everything has arrived, so a phone that was signed out meanwhile stores nothing.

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
- **A watch** that still has readings holds back its night, for a day at most, because a recording never changes afterwards.
- **Conflicts** wait in the settings, where the user keeps one of both versions. Everything else goes on meanwhile. Readings follow the decision about their night.
- **Alarms.** An alarm that is new on a phone is off until the user turns it on there, so two phones do not both ring. Another device can change an alarm that is on, but deleting it asks first. An alarm that goes off does not change until it is over.
- **Settings** that were never touched give way to those of the account.
- **Accounts.** The data on the phone joins the first account. Another account gets files of its own, and only the alarms of the account in use ring. Signing out keeps everything on the phone.
- **Encryption** is decided before anything is sent. A phone without the key of an encrypted account sends and receives nothing until it is unlocked, and everything on it keeps working.
- **An export** on the phone contains readable records. It needs no server.
- **A record that breaks a limit** stays on the phone, counts as waiting, and holds up nothing else.

The connection has to be encrypted. The app accepts certificates from an authority that you installed on the phone yourself.

## Encryption

Every account uses one RSAuth vault and one record format. The default opening policy lets the server give a signed-in device a wrapped key and open the account for an authorized job. Only my devices makes a new data key and removes the server copy. Switching back deposits a sealed copy of the current key.

- A live record body is `{ "kid": "…", "sealed": "…" }`. RSAuth binds the payload to the kind and id of the record. A deletion has a null body.
- Sync requires an initialized vault. The server refuses unencrypted data and envelopes under the wrong key. A device without a validated key waits before uploading.
- The device remembers the checked account by server address and the username the person entered. Only my devices refuses missing or stale vault information when the device has seen the account before.
- Recordings encrypted under a retired key are listed by `GET /api/v1/records/outdated`. An unlocked device re-encrypts them under the current key and resumes that work after interruptions.

### What the Server Still Knows

- Ids and kinds of records, how many there are, their sizes, and when each was sent. A phone sends a night soon after it ends, so the time of an upload can hint at when someone woke up.
- Which device is signed in when, and from which address.

### Limits

Older backups keep their previous protection. The server can delete or withhold records, and a valid envelope does not prove that the server returned the latest revision. Anyone with an old key keeps access to copies made under that key. The server supplies the web application, so unlock in a browser only when you trust that server to deliver the application.

## Reading

| Request | Answer |
| --- | --- |
| `GET /api/v1/recordings/{id}` | The readings of one night as the phone sent them |
| `GET /api/v1/records` | All records but the recordings, a page at a time from a cursor, for a browser that opens them itself |
| `GET /api/v1/export` | Encrypted backup of all records, one per line. The web viewer opens the records on the device when downloading a readable export. |
| `DELETE /api/v1/records` | Deletes every record of the account at once |

The signed-in browser calculates its reports on the device.

Every request needs the session of an account and only reaches its own records. With `make server` running, `http://localhost:3000/ui` lists all routes, including those for accounts.
