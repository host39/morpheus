# Assistants

An AI assistant can answer questions such as "How long did I sleep last night?" or "How many times did I snooze this week?" from your own server. It connects with the [Model Context Protocol](https://modelcontextprotocol.io) (MCP). Nothing is shared until you create an access token for it.

What an assistant reads goes to the company that runs its model. Choose one that you trust with your sleep, or a model on your own hardware.

An account with [end-to-end encryption](server.md#end-to-end-encryption) cannot use an assistant, because the server has nothing that it could read to one.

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

Assistants that only accept a sign-in with OAuth, such as custom connectors on websites, cannot connect yet.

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
