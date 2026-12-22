# Your Own Server

The server keeps a copy of your nights, merges several devices and shows your nights in a browser. The phone does not need it: recording, estimates and alarms work without one.

## Install

You need Docker with Compose, and a checkout of this repository.

```bash
cd deploy
cp .env.sample .env
```

Fill in `DB_PASSWORD` and `AUTH_SETUP_TOKEN` in `.env`. `openssl rand -hex 24` makes good ones. Then build the server, let it add its secrets, and start it.

```bash
docker compose build
docker compose run --rm --no-deps -T server secrets >> .env
docker compose up --detach
curl --fail http://127.0.0.1:3000/health/ready
```

Run `secrets` only once. It writes `AUTH_OPAQUE_SETUP` for passwords and `AUTH_ENCRYPTION_KEY` for the names of people. With another setup nobody can sign in with a password anymore.

The server creates and updates its tables when it starts.

## HTTPS

The server speaks plain HTTP on `127.0.0.1:3000` and must not be reachable like that from outside. Put a reverse proxy in front of it. With [Caddy](https://caddyserver.com) on the same machine, which gets the certificate itself, this is all:

```caddyfile
morpheus.example.com {
  reverse_proxy 127.0.0.1:3000
}
```

Set `AUTH_TRUSTED_PROXIES` in `.env` to the address the proxy has inside the network of the containers, usually its gateway (`docker network inspect morpheus_default`). Without it all clients share one limit for failed sign-ins.

The address then also opens the web viewer. Serve Morpheus from the root of a host name of its own, because the browser keeps your session for everything on that name.

A server that only your home network or VPN can reach is safer still.

## Accounts

Open Settings in the app with the gear on the Tonight screen, choose Connect To A Server and type its address. The first person there creates the first account.

- **First account.** It needs the `AUTH_SETUP_TOKEN` and becomes the administrator.
- **More accounts.** `AUTH_REGISTRATION` is `off`, `pending` (an administrator approves each) or `open`. Accounts never see each other's records, and an administrator does not see them in the app either. Whoever runs the server can read its database.
- **Your identity provider.** Add `oidc` to `AUTH_METHODS` and set the `AUTH_OIDC_*` values to sign in through Authelia or another OpenID Connect provider. The app does not know this yet and needs `password` as well.
- **Lost phone.** Every sign-in is a session. `GET /api/auth/sessions` lists yours, `DELETE /api/auth/sessions/{id}` ends one and `POST /api/auth/sessions/revoke-others` ends all but the current one. A phone that is signed out keeps the nights it has.

RSAuth describes [every `AUTH_` setting](https://github.com/atb00ker/rsauth/blob/main/docs/integration.md#4-configure).

## In a Browser

Open the address of the server and sign in with the account from your phone. The web viewer shows nights, trends, notes and the devices that are signed in, and downloads everything you have. It changes nothing: recording, corrections, the goal and alarms stay on the phone.

- Times are those of the bedroom, whatever the clock of the browser says.
- Synced in the header is when a phone last exchanged its nights.
- The browser stores the session and no nights. Signing out, or ending that session from another device, removes them from the screen.

## With an Assistant

[Assistants](assistants.md) explains how an AI assistant reads your nights through `/mcp`, and how to stop it.

## Backups

Back up the database and `.env` together, and keep them apart from the server.

```bash
docker compose exec -T postgres pg_dump --username morpheus --format custom morpheus > morpheus.backup
```

To restore, start with an empty database volume and the old `.env`:

```bash
docker compose up --detach --wait postgres
docker compose exec -T postgres pg_restore --username morpheus --dbname morpheus --exit-on-error < morpheus.backup
docker compose exec -T postgres psql --username morpheus --dbname morpheus \
  --command "UPDATE histories SET id = gen_random_uuid()"
docker compose up --detach
```

The `UPDATE` matters. It makes every device compare all of its records, so nights that are newer than the backup come back from the phones.

`scripts/test-deployment.sh` runs these steps with made-up data on every pull request.

## What the Logs Say

Method, path, status, time taken, a request id, account ids and how many records were exchanged. Never a record, a password or a token.

## Settings

| Variable | Default | Meaning |
| --- | --- | --- |
| `ENVIRONMENT` | none, `production` in Compose | `local` also serves the API documentation at `/ui` |
| `HOST`, `PORT` | `127.0.0.1`, `3000` | Where the server listens. The image listens on `0.0.0.0` inside its container |
| `LOG_LEVEL` | `info` | `debug`, `info`, `warn` or `error` |
| `CORS_ALLOWED_ORIGINS` | none | Addresses of web apps on other hosts, separated by commas |
| `WEB_DIR` | none, set in the image | Folder with the built web viewer. Without it the server only has the API |
| `AUTO_MIGRATE` | `true` | `false` only checks the tables. Run `server migrate` before each update then |
| `AUTH_ACCESS_TOKENS` | `true` | Whether people can create access tokens for [assistants](assistants.md) |
| `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD` | set by Compose except the password | The PostgreSQL database |
| `DB_SSL`, `DB_SSL_ROOT_CERT` | on outside `local` | Encrypts the connection to the database and checks its certificate |
