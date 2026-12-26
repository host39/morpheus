#!/usr/bin/env bash
# Follows docs/server.md with throwaway data: builds the image, starts deploy/compose.yml, then
# restores a backup into an empty database.
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../deploy"
export COMPOSE_PROJECT_NAME=morpheus-test SERVER_PORT=3999
work="$(mktemp -d)"
[[ ! -e .env ]] || { echo "deploy/.env exists, so this is not a machine for tests" >&2; exit 1; }
trap 'docker compose logs server || true; docker compose down --volumes || true; rm -rf .env "$work"' EXIT

wait_until_ready() {
  curl --silent --show-error --fail --retry 30 --retry-delay 1 --retry-all-errors \
    "http://127.0.0.1:$SERVER_PORT/health/ready"
}
query() {
  docker compose exec -T postgres psql --username morpheus --dbname morpheus \
    --set ON_ERROR_STOP=1 --tuples-only --no-align "$@"
}

echo "DB_PASSWORD=$(openssl rand -hex 24)" > .env
echo "AUTH_SETUP_TOKEN=$(openssl rand -hex 24)" >> .env
echo "AUTH_PUBLIC_URL=http://localhost:$SERVER_PORT" >> .env
docker compose build server
docker compose run --rm --no-deps -T server secrets >> .env
docker compose up --detach
wait_until_ready
page="$(curl --silent --show-error --fail "http://127.0.0.1:$SERVER_PORT/")"
[[ "$page" == *"<title>Morpheus</title>"* ]]

query --command "
  INSERT INTO auth.users (created_at, updated_at, id, username, display_name, role)
  VALUES (now(), now(), gen_random_uuid(), 'ada', 'sealed name', 'user');
  INSERT INTO auth.vaults (created_at, updated_at, epoch, user_id, kid, verifier, seal, scheme)
  SELECT now(), now(), 1, id, 'sample', 'sample', 'sample', 'rsauth/v1' FROM auth.users;
  INSERT INTO histories (user_id, revision) SELECT user_id, 1 FROM auth.vaults;
  INSERT INTO records (user_id, kind, id, revision, body)
  SELECT user_id, 'ring', gen_random_uuid(), 1,
    '{\"kid\":\"sample\",\"sealed\":\"example\"}' FROM auth.vaults;
  INSERT INTO auth.sessions (created_at, last_used_at, expires_at, id, user_id, token_hash, assurance, methods)
  SELECT now(), now(), now() + interval '1 day', gen_random_uuid(), id,
    sha256('test session'::bytea), 'aal1', ARRAY['password'] FROM auth.users;
  INSERT INTO auth.access_tokens (created_at, expires_at, id, user_id, token_hash, name, scopes)
  SELECT now(), now() + interval '1 day', gen_random_uuid(), id,
    sha256('test token'::bytea), 'test assistant', ARRAY['read'] FROM auth.users;"
rows="SELECT id, user_id, body FROM records; SELECT id FROM auth.users"
query --command "$rows" > "$work/before"
docker compose exec -T postgres pg_dump --username morpheus --format custom morpheus > "$work/backup"

docker compose down --volumes
docker compose up --detach --wait postgres
docker compose exec -T postgres pg_restore --username morpheus --dbname morpheus \
  --exit-on-error < "$work/backup"
access_counts="SELECT (SELECT count(*) FROM auth.sessions), (SELECT count(*) FROM auth.access_tokens)"
[[ "$(query --command "$access_counts")" == "1|1" ]]
query --single-transaction \
  --command "UPDATE histories SET id = gen_random_uuid()" \
  --command "DELETE FROM auth.sessions; DELETE FROM auth.access_tokens"
[[ "$(query --command "$access_counts")" == "0|0" ]]
docker compose up --detach
wait_until_ready
query --command "$rows" > "$work/after"
diff "$work/before" "$work/after"
[[ -s "$work/after" ]]
echo "The restored server has the same records."
