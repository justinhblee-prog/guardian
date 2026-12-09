ALTER TABLE guardian_update_manifests
  ADD COLUMN IF NOT EXISTS public_to_users BOOLEAN NOT NULL DEFAULT FALSE;

-- Existing DEV and STABLE behavior is unchanged. No historical BETA manifest
-- becomes public automatically; an administrator must explicitly publish it
-- with publicToUsers=true after validation.
