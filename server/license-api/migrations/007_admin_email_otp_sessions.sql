-- Email OTP challenges and revocable administrator sessions.
CREATE TABLE IF NOT EXISTS guardian_admin_auth_challenges (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  email varchar(254) NOT NULL,
  code_hash char(64) NOT NULL,
  attempts integer NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 5),
  expires_at timestamptz NOT NULL,
  consumed_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS guardian_admin_auth_challenges_email_time_idx
  ON guardian_admin_auth_challenges(email, created_at DESC);

CREATE TABLE IF NOT EXISTS guardian_admin_sessions (
  token_hash char(64) PRIMARY KEY,
  email varchar(254) NOT NULL,
  expires_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  last_seen_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS guardian_admin_sessions_expiry_idx
  ON guardian_admin_sessions(expires_at);
