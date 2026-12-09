ALTER TABLE guardian_update_manifests
  DROP CONSTRAINT IF EXISTS guardian_update_manifests_track_check;

ALTER TABLE guardian_update_manifests
  ADD CONSTRAINT guardian_update_manifests_track_check
  CHECK (track IN ('FREE', 'PAID', 'LICENSE', 'PREMIUM'));

ALTER TABLE guardian_update_manifests
  ADD COLUMN IF NOT EXISTS public_to_users BOOLEAN NOT NULL DEFAULT FALSE;

-- Existing BETA manifests remain private. An administrator must explicitly
-- republish a validated BETA manifest with publicToUsers=true to expose it.
