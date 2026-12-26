# Assistants

An AI assistant can answer questions such as "How long did I sleep last night?" or "How many times did I snooze this week?" from your own server. It connects with the [Model Context Protocol](https://modelcontextprotocol.io) (MCP). The hosted connection requires an access token that you create.

What an assistant reads goes to the company that runs its model. Choose one that you trust with your sleep, or a model on your own hardware.

Hosted MCP works for accounts set to **The server can open my data**. The server opens one account at a time and forgets the key after the report. If the server is already opening a report, retry shortly. For **Only my devices**, run the read-only Copilot plugin locally on an unlocked device. See [Who Can Open My Data](server.md#end-to-end-encryption).

## Connect

1. Open your server in a browser, then Settings, Devices And Access, and choose Connect An Assistant.
2. Give it a name and a lifetime, enter your password and copy the token. It is shown once.
3. Add the address `https://morpheus.example.com/mcp` to the assistant, with the header `Authorization: Bearer <token>`.

With Claude Code:

```bash
claude mcp add --transport http morpheus https://morpheus.example.com/mcp \
  --header "Authorization: Bearer $MORPHEUS_TOKEN"
```

Other clients that let you set a header work the same way, usually with a configuration like this:

```json
{
  "mcpServers": {
    "morpheus": {
      "type": "http",
      "url": "https://morpheus.example.com/mcp",
      "headers": { "Authorization": "Bearer <token>" }
    }
  }
}
```

OAuth-only connectors are tracked in [#82](https://github.com/host39/morpheus/issues/82).

## Tools

| Tool | Answers |
| --- | --- |
| `list_nights` | Nights and naps, the latest first, with times, totals, tags, rating and alarms. All days, or `from` and `to`, or one `tag`, in pages of up to 31 |
| `get_night` | One night with its estimated stages, awakenings, score, regularity, snoring and heart rate |
| `summarize_days` | Averages, sleep debt and regularity of up to 200 days, week by week, and against as many days before |
| `list_alarms` | Every alarm that rang in up to 100 days, with its label, its snoozes and the totals |

- **Units** are in the names, such as `asleepMinutes` and `efficiencyPercent`. Moments carry their offset from UTC, in the time zone of the bedroom.
- **Estimates** come from the same rules as in the app. `basis` says whether a night was estimated from movement or only its times are known.
- **Missing data** is `null` and never a zero. `readings_missing` marks a night whose readings have not arrived, and `syncedAt` says how old the copy on the server is.

## What It Cannot Do

- **Change anything.** There is no tool that writes, and the token opens no other part of the server, not even your account.
- **Read private notes.** It only learns that a night has one.
- **Stay after you revoke it.** Revoke the token under Devices And Access, and the next request is refused. A new password also ends every token of the account. Tokens expire on their own after 30 days, 90 days or a year.

The server logs that a request was made and never what was asked or answered. `AUTH_ACCESS_TOKENS=false` turns access tokens off for everyone on the server.

## Copilot on a Device

The Morpheus read-only plugin runs the same tools inside Copilot on the invoking device. It uses its own revocable Morpheus session. Enter your server origin, username and password when setup asks. If only your devices may open the account, supply the passphrase or recovery key for that device. The plugin keeps the session and data key on the device and discards opened records after the tool call. Tool answers become part of the chat.

Build the plugin and its manifest with `bash scripts/copilot-plugin.sh FOLDER`. Use a Copilot installation with plugins enabled. Add the generated manifest and module to a plugin source that your installation can read. For Copilot in a browser, add its origin to the Morpheus server’s `CORS_ALLOWED_ORIGINS`. The first version uses password sign-in without a second factor. End the plugin session under **Devices And Access** to revoke it.
