# Data on the Server

Morpheus stores one encrypted record format for every account. A database copy contains neither the sleep values nor the keys needed to read the records on its own.

| Record | Inside the encrypted body |
| --- | --- |
| Night | Sleep times, corrections, tags, rating and note |
| Recording | Movement, light, breathing and other sensor readings when available |
| Alarm | Schedule, label, challenge and wake-up settings |
| Ring | Alarm occurrence, snoozes, checks and outcome |
| Settings | Sleep goal, chart settings and lullaby preferences |

A record leaves its account id, kind, id, revision, approximate size and upload time outside the envelope. A deleted record has a null body. The history table keeps the account’s sync cursor and last sync time. The server cannot look up a note, date or sleep value from those fields.

## Who Can Open It

- **The server can open my data** is the default. RSAuth holds a sealed copy of the account key. An authorized hosted MCP call opens it for one job, uses the shared reporting engine and drops the key afterwards.
- **Only my devices** removes the server copy and replaces the keys. Keep at least one way to unlock. A server that previously opened the account may still hold data it read under an earlier key.
- The signed-in web pages calculate all reports on the device. The Copilot plugin also opens the records on the device. The browser keeps the wrapped key during its session and holds opened sleep records in memory.

Keep the server's encryption key separate from database backups. For deployment setup, restore and revocation, see [Server](server.md).
