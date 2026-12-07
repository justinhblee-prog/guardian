-- PostgreSQL schema for Guardian license issuance and device activations.
CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE TABLE IF NOT EXISTS products (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  code text NOT NULL UNIQUE,
  name text NOT NULL,
  entitlement text NOT NULL CHECK (entitlement IN ('pro')),
  active boolean NOT NULL DEFAULT true,
  created_at timestamptz NOT NULL DEFAULT now()
);

INSERT INTO products(code, name, entitlement)
VALUES
  ('guardian-pro', 'Guardian Pro', 'pro'),
  ('guardian-android-pro', 'Guardian Android Pro (legacy)', 'pro')
ON CONFLICT (code) DO NOTHING;

CREATE TABLE IF NOT EXISTS customers (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  name varchar(120) NOT NULL,
  email varchar(254) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX IF NOT EXISTS customers_email_lower_uq ON customers (lower(email));

CREATE TABLE IF NOT EXISTS licenses (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  license_ref text NOT NULL UNIQUE,
  product_id uuid NOT NULL REFERENCES products(id),
  customer_id uuid REFERENCES customers(id) ON DELETE SET NULL,
  order_ref varchar(120),
  key_salt text NOT NULL,
  key_hash text NOT NULL,
  key_lookup text NOT NULL UNIQUE,
  status text NOT NULL DEFAULT 'active' CHECK (status IN ('active','revoked','expired')),
  expires_at timestamptz NOT NULL,
  max_devices integer NOT NULL DEFAULT 3 CHECK (max_devices BETWEEN 1 AND 20),
  created_at timestamptz NOT NULL DEFAULT now(),
  revoked_at timestamptz,
  key_ciphertext text,
  key_iv varchar(32),
  key_tag varchar(32),
  email_delivery_status text NOT NULL DEFAULT 'not_sent' CHECK (email_delivery_status IN ('not_sent','sent','failed')),
  email_last_sent_at timestamptz,
  email_last_error varchar(64)
);
CREATE INDEX IF NOT EXISTS licenses_status_expiry_idx ON licenses(status, expires_at);

CREATE TABLE IF NOT EXISTS activations (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  license_id uuid NOT NULL REFERENCES licenses(id),
  device_binding text NOT NULL,
  app_version text NOT NULL DEFAULT '',
  activated_at timestamptz NOT NULL DEFAULT now(),
  last_seen_at timestamptz NOT NULL DEFAULT now(),
  deactivated_at timestamptz,
  UNIQUE (license_id, device_binding)
);
CREATE INDEX IF NOT EXISTS activations_active_license_idx
  ON activations(license_id) WHERE deactivated_at IS NULL;

CREATE TABLE IF NOT EXISTS license_events (
  id bigserial PRIMARY KEY,
  license_id uuid REFERENCES licenses(id),
  event_type text NOT NULL,
  actor text NOT NULL,
  metadata jsonb NOT NULL DEFAULT '{}'::jsonb,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS license_events_license_time_idx ON license_events(license_id, created_at DESC);

-- Shared API rate-limit windows. Expired buckets are pruned periodically by the API.
CREATE TABLE IF NOT EXISTS api_rate_limit_buckets (
  bucket_key text PRIMARY KEY,
  window_started_at timestamptz NOT NULL,
  request_count integer NOT NULL CHECK (request_count > 0)
);
CREATE INDEX IF NOT EXISTS api_rate_limit_buckets_window_idx
  ON api_rate_limit_buckets(window_started_at);


-- Customer support inbox: public submissions are rate-limited and ticket access
-- is protected by a one-time random customer token (only its hash is stored).
CREATE TABLE IF NOT EXISTS support_tickets (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  ticket_ref text NOT NULL UNIQUE,
  access_token_hash text NOT NULL,
  email text NOT NULL DEFAULT '',
  category text NOT NULL CHECK (category IN ('question','bug','suggestion','billing','license')),
  subject text NOT NULL,
  message text NOT NULL,
  status text NOT NULL DEFAULT 'open' CHECK (status IN ('open','in_progress','answered','closed')),
  admin_reply text NOT NULL DEFAULT '',
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  replied_at timestamptz
);
CREATE INDEX IF NOT EXISTS support_tickets_status_time_idx
  ON support_tickets(status, created_at DESC);

-- Administrator email OTP challenges and hashed, revocable sessions.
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


-- Customer-submitted Guardian Pro license applications with admin approval.
CREATE TABLE IF NOT EXISTS license_applications (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  request_ref uuid NOT NULL UNIQUE DEFAULT gen_random_uuid(),
  access_token_hash char(64) NOT NULL,
  customer_name varchar(120) NOT NULL,
  customer_email varchar(254) NOT NULL,
  order_ref varchar(120),
  request_note varchar(1000) NOT NULL DEFAULT '',
  status text NOT NULL DEFAULT 'pending' CHECK (status IN ('pending','approved','rejected')),
  delivery_status text NOT NULL DEFAULT 'pending' CHECK (delivery_status IN ('pending','available','delivered','not_applicable')),
  license_key_ciphertext text,
  license_key_iv varchar(32),
  license_key_tag varchar(32),
  license_id uuid REFERENCES licenses(id) ON DELETE SET NULL,
  admin_note varchar(1000) NOT NULL DEFAULT '',
  reviewed_by varchar(254),
  reviewed_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CHECK (
    (status='pending' AND reviewed_at IS NULL AND license_id IS NULL AND delivery_status='pending'
      AND license_key_ciphertext IS NULL AND license_key_iv IS NULL AND license_key_tag IS NULL)
    OR (status='approved' AND reviewed_at IS NOT NULL AND license_id IS NOT NULL AND (
      (delivery_status='available' AND license_key_ciphertext IS NOT NULL AND license_key_iv IS NOT NULL AND license_key_tag IS NOT NULL)
      OR (delivery_status='delivered' AND license_key_ciphertext IS NULL AND license_key_iv IS NULL AND license_key_tag IS NULL)
    ))
    OR (status='rejected' AND reviewed_at IS NOT NULL AND license_id IS NULL AND delivery_status='not_applicable'
      AND license_key_ciphertext IS NULL AND license_key_iv IS NULL AND license_key_tag IS NULL)
  )
);
CREATE INDEX IF NOT EXISTS license_applications_status_time_idx ON license_applications(status,created_at DESC);
CREATE INDEX IF NOT EXISTS license_applications_email_time_idx ON license_applications(lower(customer_email),created_at DESC);
