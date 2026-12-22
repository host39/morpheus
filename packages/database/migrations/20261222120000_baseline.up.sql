-- The whole schema of Morpheus. Until 1.0.0 a change edits this file. RSAuth keeps its own tables
-- in the schema `auth`.

CREATE TABLE histories (
  synced_at timestamptz NOT NULL DEFAULT now(),
  revision  bigint      NOT NULL DEFAULT 0,
  user_id   uuid        PRIMARY KEY REFERENCES auth.users (id) ON DELETE CASCADE,
  id        uuid        NOT NULL DEFAULT gen_random_uuid()
);

COMMENT ON COLUMN histories.revision IS 'Revision of the latest change in the account. The row is locked while an account syncs';
COMMENT ON COLUMN histories.synced_at IS 'When a device last synced, also without a change';
COMMENT ON COLUMN histories.id IS 'Part of every cursor. A new id makes every device compare all of its records again';

CREATE TABLE records (
  stored_at timestamptz NOT NULL DEFAULT now(),
  revision  bigint      NOT NULL,
  user_id   uuid        NOT NULL REFERENCES auth.users (id) ON DELETE CASCADE,
  id        uuid        NOT NULL,
  day       date        CHECK ((day IS NOT NULL) = (kind = 'night' AND body IS NOT NULL)),
  kind      text        NOT NULL CHECK (kind IN ('night', 'recording', 'alarm', 'ring', 'settings')),
  body      jsonb,
  PRIMARY KEY (user_id, kind, id),
  UNIQUE (user_id, revision)
);

CREATE INDEX records_user_id_day_idx ON records (user_id, day) WHERE day IS NOT NULL;

COMMENT ON COLUMN records.day IS 'The evening a night belongs to, or the day of a nap';
COMMENT ON COLUMN records.body IS 'The record as docs/sync.md describes it, or null once it is deleted';
