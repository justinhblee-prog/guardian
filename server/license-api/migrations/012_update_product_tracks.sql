ALTER TABLE guardian_update_manifests
  ADD COLUMN IF NOT EXISTS track TEXT NOT NULL DEFAULT 'FREE'
  CHECK (track IN ('FREE', 'LICENSE', 'PREMIUM'));

ALTER TABLE guardian_update_manifests
  DROP CONSTRAINT IF EXISTS guardian_update_manifests_channel_version_code_key;

ALTER TABLE guardian_update_manifests
  DROP CONSTRAINT IF EXISTS guardian_update_manifests_channel_track_version_code_key;

ALTER TABLE guardian_update_manifests
  ADD CONSTRAINT guardian_update_manifests_channel_track_version_code_key
  UNIQUE (channel, track, version_code);

CREATE INDEX IF NOT EXISTS guardian_update_manifests_track_published_idx
  ON guardian_update_manifests(channel, track, version_code DESC)
  WHERE published = TRUE;
