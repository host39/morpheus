# Your Own Server

The server keeps a copy of your nights, merges several devices and shows your nights in a browser. The phone does not need it: recording, estimates and alarms work without one.

## Install

You need Docker with Compose, and a checkout of this repository.

```bash
cd deploy
cp .env.sample .env
```

Fill in `DB_PASSWORD`, `AUTH_SETUP_TOKEN` and `AUTH_PUBLIC_URL` in `.env`. `openssl rand -hex 24` makes a good password and token. Then build the server, let it add its secrets, and start it.

```bash
docker compose build
docker compose run --rm --no-deps -T server secrets >> .env
docker compose up --detach
curl --fail http://127.0.0.1:3000/health/ready
```

Run `secrets` only once. It writes `AUTH_OPAQUE_SETUP` for passwords and `AUTH_ENCRYPTION_KEY` for display names and the server copies of account keys. With another setup nobody can sign in with a password anymore.

The server creates and updates its tables when it starts.

## HTTPS

The server speaks plain HTTP on `127.0.0.1:3000` and must not be reachable like that from outside. Put a reverse proxy in front of it. With [Caddy](https://caddyserver.com) on the same machine, which gets the certificate itself, this is all:

```caddyfile
morpheus.example.com {
  reverse_proxy 127.0.0.1:3000
}
```

Set `AUTH_PUBLIC_URL` in `.env` to this address, such as `https://morpheus.example.com`. A sign-in is made for one address, so a dishonest server cannot pass yours on, and nobody can sign in at another one. In the app, type the same address.

Set `AUTH_TRUSTED_PROXIES` in `.env` to the address the proxy has inside the network of the containers, usually its gateway (`docker network inspect morpheus_default`). Without it all clients share one limit for failed sign-ins.

The address then also opens the web viewer. Serve Morpheus from the root of a host name of its own, because the browser keeps your session for everything on that name.

A server that only your home network or VPN can reach is safer still.

## Accounts

Open Settings in the app with the gear on the Tonight screen, choose Connect To A Server and type its address. The first person there creates the first account.

- **First account.** It needs the `AUTH_SETUP_TOKEN` and becomes the administrator.
- **More accounts.** `AUTH_REGISTRATION` is `off`, `pending` (an administrator approves each) or `open`. Accounts never see each other's records, and an administrator does not see them in the app either. Access to health data from a running server follows each person’s [encryption setting](#end-to-end-encryption).
- **Your identity provider.** Add `oidc` to `AUTH_METHODS` and set the `AUTH_OIDC_*` values to sign in through Authelia or another OpenID Connect provider. The app does not know this yet and needs `password` as well.
- **Lost phone.** Every sign-in is a session. `GET /api/auth/sessions` lists yours, `DELETE /api/auth/sessions/{id}` ends one and `POST /api/auth/sessions/revoke-others` ends all but the current one. A phone that is signed out keeps the nights it has.

RSAuth describes [every `AUTH_` setting](https://github.com/atb00ker/rsauth/blob/main/docs/integration.md#4-configure). The server does not start with one that does nothing, for example `AUTH_OPAQUE_SETUP` without `password` in `AUTH_METHODS`.

## In a Browser

Open the address of the server and sign in with the account from your phone. The web viewer shows nights, trends, notes and the devices that are signed in, and downloads everything you have. It changes nothing: recording, corrections, the goal and alarms stay on the phone.

- Times are those of the bedroom, whatever the clock of the browser says.
- Synced in the header is when a phone last exchanged its nights.
- The browser calculates reports locally. It opens the account automatically when the server can open it. For **Only my devices**, unlock the browser with a way you kept.
- The browser keeps the wrapped key until sign-out or session expiry. Nights stay in the open page’s memory.

## End-To-End Encryption

Every account encrypts nights, alarms and settings before upload. The app creates the key at first sign-in. Under **Who Can Open My Data**, choose either setting.

- **The server can open my data** is the default. New signed-in devices can open the account automatically. The server can also run the read-only assistant tools you authorize.
- **Only my devices** removes the server’s copy and replaces the keys. Keep the recovery key the phone shows you. Password, passphrase and security-key slots are available as additional ways to unlock where supported. The server cannot open the new key for hosted assistants. An authorized device can run the Copilot tools locally.
- **Switching back** gives the server a sealed copy of the current key. Replacing a key takes another sync to update records that still use the old one.
- **What the server still sees** includes record counts, kinds and sizes, and when they were uploaded. Turning on **Only my devices** cannot take back data the server could previously read.

This upgrade uses a fresh database. Use a new empty volume for the new version and keep any older installation and its backups separate. Check for any history that must be kept before scheduling the cutover. The new server does not read the previous database format.

## With an Assistant

[Assistants](assistants.md) explains how an AI assistant reads your nights through `/mcp`, and how to stop it.

## Backups

Back up the database and configuration separately. Store `AUTH_ENCRYPTION_KEY` apart from the database backup. A copy of both can open accounts that allow server access. Keep the previous key as long as a backup needs it.

```bash
docker compose exec -T postgres pg_dump --username morpheus --format custom morpheus > morpheus.backup
```

To restore a backup from the current format, start with an empty database volume and the old `.env`. Keep the app stopped and block public access during recovery.

```bash
docker compose up --detach --wait postgres
docker compose exec -T postgres pg_restore --username morpheus --dbname morpheus --exit-on-error < morpheus.backup
docker compose exec -T postgres psql --username morpheus --dbname morpheus \
  --set ON_ERROR_STOP=1 --single-transaction \
  --command "UPDATE histories SET id = gen_random_uuid()" \
  --command "DELETE FROM auth.sessions; DELETE FROM auth.access_tokens"
docker compose up --detach
```

The `UPDATE` matters. It makes every device compare all of its records, so nights that are newer than the backup come back from the phones.

The restored sessions and access tokens are revoked. Devices sign in again. Issue new tokens for integrations that still need access. Before reopening the server, review which users and administrators are enabled. Reapply removals and permission changes made since the backup, reset passwords that rolled back, and review restored sign-in methods and recovery settings.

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
| `AUTH_PUBLIC_URL` | none, required | The address that people open, without a path. It needs `https`, except for this computer (`http://localhost:3000`) |
| `AUTH_ACCESS_TOKENS` | `true` | Whether people can create access tokens for [assistants](assistants.md) |
| `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD` | set by Compose except the password | The PostgreSQL database |
| `DB_SSL`, `DB_SSL_ROOT_CERT` | on outside `local` | Encrypts the connection to the database and checks its certificate |
