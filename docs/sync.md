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
- **An export** on the phone has the same lines as the one of the server, always in plain text. It needs no server.
- **A record that breaks a limit** stays on the phone, counts as waiting, and holds up nothing else.

The connection has to be encrypted, whether the account is or not. The app accepts certificates from an authority that you installed on the phone yourself.

## Encryption

An account can be encrypted end to end. Then only the devices of the user can read the records. [`packages/records`](../packages/records) has the format, [`packages/client`](../packages/client) the side of the phone, and [RSAuth](https://github.com/atb00ker/rsauth/blob/main/docs/adr/007-e2ee-vault.md) the keys.

- **The body** of an encrypted record is `{ "kid": "…", "sealed": "…" }`. `kid` names the key. The kind and the id of the record are part of the encryption, so a record that was changed or moved to another id does not open.
- **The key** is made on the phone and never leaves the devices of the user in a readable form. The server keeps it wrapped once for each way to unlock: a recovery key, which is required, and if the user wants the password of the account, passphrases and security keys. An Android phone keeps it encrypted by the Android Keystore, and a browser only in memory.
- **Changes** to an encrypted account have to be encrypted with the current key. Anything else is `409` with `ENCRYPTION_REQUIRED` or `ENCRYPTION_KEY_REPLACED`, and nothing is stored. In an account without encryption, encrypted records are `409` with `ENCRYPTION_OFF`.
- **Turning it on** first creates the key on the server and then sends every record again. `GET /api/v1/records/outdated` lists those that are still plain or have an older key.
- **Replacing the key** works the same way. The old key is stored encrypted with the new one until every record has the new one, so a stop in between loses nothing.
- **Turning it off** first asks the server whether it would allow it. Then it sends every record again in plain text through `POST /api/v1/decrypt`, and deletes the key on the server last, with a signed statement that the key has ended.
- **A stop anywhere** is fine. The next sync of any unlocked phone goes on with what is left. Only turning it off does not go on by itself: the wish of the user ends with a stop or a refusal, the account stays encrypted, and the next sync encrypts again what is plain already.
- **A phone does not believe the server** when it says that encryption is off, unless the user turns it off on this phone at that moment. A signed statement is no proof either, because a server can refuse one, keep it, hide the key later and show the statement. The phone stops, keeps its key, and asks the user whether they turned it off themselves. Once they confirm it, the phone sends in plain text what only its key still opens, and forgets the key. If the key is back on the server before that, the phone goes on encrypting.
- **A key that ended does not come back.** A phone or browser that changed the key, its ways to unlock or turned encryption off refuses what the server had before, also when the server says that the change was made.
- **A phone knows an encrypted account by its name**, not by the id that the server gives it. A server that answers a sign-in with another account is refused.
- **A phone does not believe plain records** either, or ones with an earlier key, once a sync found every record encrypted with the current key. It leaves those that say something new alone and counts them under Cannot Be Read On This Phone. When another phone turns encryption off, it reads them again once the user confirms that. If that phone is lost halfway, replacing the key accepts what it left.

### What the Server Still Knows

- Ids and kinds of records, how many there are, their sizes, and when each was sent. A phone sends a night soon after it ends, so the time of an upload can hint at when someone woke up.
- Which device is signed in when, and from which address.

### What Encryption Does Not Do

- It does not reach old backups of the server. Those from before it was turned on stay readable.
- It does not wipe the disk of the server. PostgreSQL drops the plain rows when it cleans up its tables, but traces can stay in its files, its write-ahead log and the snapshots of the disk for longer. An account that is encrypted before its first night never leaves any.
- It cannot stop a server from deleting records, holding back new ones, or sending an older version of one as if it were new. A record proves that a device with the key wrote it, but not that it is the latest.
- It cannot protect the first sync of a phone after it got the key. Until that sync is complete, the phone also accepts plain records and ones with an earlier key, because a phone may have sent them before, and encrypts them. A server can add false ones among them. The web viewer keeps nothing, so it always accepts them.
- Removing a way to unlock does not take the key from someone who already used it. Replacing the key does, for everything that is sent from then on.
- A phone that signs in for the first time cannot tell that the server hides the encryption of the account. Look at End-To-End Encryption in its settings before it records.
- The web viewer runs code that the server delivers, so unlock there only if you trust the server ([ADR 003](adr/003-web-viewer.md)).

## Reading

| Request | Answer |
| --- | --- |
| `GET /api/v1/account` | The sleep goal, the tags in use and when a phone last synced |
| `GET /api/v1/nights?from=2026-12-01&to=2026-12-31` | Nights and naps of up to 400 days with their estimate and alarms. A night belongs to its evening |
| `GET /api/v1/nights/search?text=storm&tag=travel` | The latest 100 nights with these words in the note, this tag, or both |
| `GET /api/v1/nights/{id}` | One night with everything the current rules say about it: stages, totals, score, readings, sounds and alarms |
| `GET /api/v1/trends?from=2026-12-01&to=2026-12-31` | Up to 200 days side by side, compared with as many before them. `tag` limits the averages |
| `GET /api/v1/recordings/{id}` | The readings of one night as the phone sent them |
| `GET /api/v1/records` | All records but the recordings, a page at a time from a cursor, for a browser that opens them itself |
| `GET /api/v1/export` | Everything in the account, one change per line. Sending the lines to `/api/v1/sync` of any account restores them. The lines of an encrypted account stay encrypted, and the web viewer decrypts them when it downloads them |
| `DELETE /api/v1/records` | Deletes every record of the account at once |

The first five need an account that the server can read, and answer `409` with `ACCOUNT_ENCRYPTED` for the others.

Every request needs the session of an account and only reaches its own records. With `make server` running, `http://localhost:3000/ui` lists all routes, including those for accounts.
