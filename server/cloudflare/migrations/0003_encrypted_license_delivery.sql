-- Encrypted delivery escrow for administrator-issued D1 license keys.
-- Ciphertext is AES-256-GCM; the encryption key is derived from a Worker secret.
-- Plaintext keys are never stored in D1.
CREATE TABLE IF NOT EXISTS license_key_deliveries (
  license_id TEXT PRIMARY KEY REFERENCES licenses(id) ON DELETE CASCADE,
  recipient_email TEXT NOT NULL CHECK (length(recipient_email) BETWEEN 3 AND 254),
  key_ciphertext TEXT NOT NULL,
  key_iv TEXT NOT NULL CHECK (length(key_iv) = 24),
  key_tag TEXT NOT NULL CHECK (length(key_tag) = 32),
  send_status TEXT NOT NULL DEFAULT 'pending' CHECK (send_status IN ('pending','sent','failed')),
  send_attempts INTEGER NOT NULL DEFAULT 0 CHECK (send_attempts >= 0),
  last_sent_at INTEGER,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS license_key_deliveries_status_idx
  ON license_key_deliveries(send_status, updated_at DESC);
