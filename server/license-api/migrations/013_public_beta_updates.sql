BEGIN;

-- Normalize legacy paid product labels before enforcing the two canonical
-- product entitlements. Refuse ambiguous duplicate versions rather than
-- silently selecting or discarding a published APK.
ALTER TABLE guardian_update_manifests
  DROP CONSTRAINT IF EXISTS guardian_update_manifests_track_check;

DO $$
BEGIN
  IF EXISTS (
    SELECT 1
    FROM guardian_update_manifests
    WHERE track IN ('PAID', 'LICENSE', 'PREMIUM')
    GROUP BY channel, version_code
    HAVING count(*) > 1
  ) THEN
    RAISE EXCEPTION
      'Cannot normalize legacy paid update tracks: duplicate channel/version_code rows require manual reconciliation';
  END IF;
END $$;

UPDATE guardian_update_manifests
SET track = 'PAID'
WHERE track IN ('LICENSE', 'PREMIUM');

ALTER TABLE guardian_update_manifests
  ADD CONSTRAINT guardian_update_manifests_track_check
  CHECK (track IN ('FREE', 'PAID'));

ALTER TABLE guardian_update_manifests
  ADD COLUMN IF NOT EXISTS public_to_users BOOLEAN NOT NULL DEFAULT FALSE;

-- Existing BETA manifests remain private. An administrator must explicitly
-- republish a validated BETA manifest with publicToUsers=true to expose it.

COMMIT;
