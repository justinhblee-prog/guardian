-- Keep admin-issued PRO license keys recoverable only through authenticated admin endpoints.
-- AES-256-GCM ciphertext is written by the API; plaintext keys are never stored.
ALTER TABLE licenses
  ADD COLUMN IF NOT EXISTS key_ciphertext text,
  ADD COLUMN IF NOT EXISTS key_iv varchar(32),
  ADD COLUMN IF NOT EXISTS key_tag varchar(32),
  ADD COLUMN IF NOT EXISTS email_delivery_status text NOT NULL DEFAULT 'not_sent',
  ADD COLUMN IF NOT EXISTS email_last_sent_at timestamptz,
  ADD COLUMN IF NOT EXISTS email_last_error varchar(64);

DO $$
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM pg_constraint
    WHERE conname = 'licenses_email_delivery_status_check'
      AND conrelid = 'licenses'::regclass
  ) THEN
    ALTER TABLE licenses
      ADD CONSTRAINT licenses_email_delivery_status_check
      CHECK (email_delivery_status IN ('not_sent','sent','failed'));
  END IF;
END $$;

CREATE INDEX IF NOT EXISTS licenses_email_delivery_status_idx
  ON licenses(email_delivery_status, created_at DESC);
