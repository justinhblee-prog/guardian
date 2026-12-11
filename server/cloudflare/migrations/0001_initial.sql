-- Guardian Cloudflare D1 initial schema.
-- Application code supplies canonical UUID strings and UTC epoch milliseconds.
-- Do not run against production until a separately reviewed data migration exists.
PRAGMA foreign_keys = ON;

CREATE TABLE IF NOT EXISTS products (
  id TEXT PRIMARY KEY,
  code TEXT NOT NULL UNIQUE,
  name TEXT NOT NULL,
  entitlement TEXT NOT NULL CHECK (entitlement IN ('pro')),
  active INTEGER NOT NULL DEFAULT 1 CHECK (active IN (0, 1)),
  created_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS customers (
  id TEXT PRIMARY KEY,
  name TEXT NOT NULL CHECK (length(name) BETWEEN 1 AND 120),
  email TEXT NOT NULL CHECK (length(email) BETWEEN 3 AND 254),
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS customers_email_lower_uq ON customers(lower(email));

CREATE TABLE IF NOT EXISTS licenses (
  id TEXT PRIMARY KEY,
  license_ref TEXT NOT NULL UNIQUE,
  product_id TEXT NOT NULL REFERENCES products(id),
  customer_id TEXT REFERENCES customers(id) ON DELETE SET NULL,
  order_ref TEXT CHECK (order_ref IS NULL OR length(order_ref) <= 120),
  key_salt TEXT NOT NULL,
  key_hash TEXT NOT NULL,
  key_lookup TEXT NOT NULL UNIQUE,
  status TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active','revoked','expired')),
  expires_at INTEGER,
  max_devices INTEGER NOT NULL DEFAULT 3 CHECK (max_devices BETWEEN 1 AND 20),
  created_at INTEGER NOT NULL,
  revoked_at INTEGER
);
CREATE INDEX IF NOT EXISTS licenses_status_expiry_idx ON licenses(status, expires_at);

CREATE TABLE IF NOT EXISTS activations (
  id TEXT PRIMARY KEY,
  license_id TEXT NOT NULL REFERENCES licenses(id),
  device_binding TEXT NOT NULL CHECK (length(device_binding) = 64),
  app_version TEXT NOT NULL DEFAULT '',
  activated_at INTEGER NOT NULL,
  last_seen_at INTEGER NOT NULL,
  deactivated_at INTEGER,
  UNIQUE (license_id, device_binding)
);
CREATE INDEX IF NOT EXISTS activations_active_license_idx
  ON activations(license_id) WHERE deactivated_at IS NULL;

CREATE TABLE IF NOT EXISTS license_events (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  license_id TEXT REFERENCES licenses(id),
  event_type TEXT NOT NULL,
  actor TEXT NOT NULL,
  metadata TEXT NOT NULL DEFAULT '{}' CHECK (json_valid(metadata)),
  created_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS license_events_license_time_idx ON license_events(license_id, created_at DESC);

CREATE TABLE IF NOT EXISTS api_rate_limit_buckets (
  bucket_key TEXT PRIMARY KEY,
  window_started_at INTEGER NOT NULL,
  request_count INTEGER NOT NULL CHECK (request_count > 0)
);
CREATE INDEX IF NOT EXISTS api_rate_limit_buckets_window_idx ON api_rate_limit_buckets(window_started_at);

CREATE TABLE IF NOT EXISTS support_tickets (
  id TEXT PRIMARY KEY,
  ticket_ref TEXT NOT NULL UNIQUE,
  access_token_hash TEXT NOT NULL,
  email TEXT NOT NULL DEFAULT '',
  category TEXT NOT NULL CHECK (category IN ('question','bug','suggestion','billing','license')),
  subject TEXT NOT NULL,
  message TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'open' CHECK (status IN ('open','in_progress','answered','closed')),
  admin_reply TEXT NOT NULL DEFAULT '',
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,
  replied_at INTEGER
);
CREATE INDEX IF NOT EXISTS support_tickets_status_time_idx ON support_tickets(status, created_at DESC);

CREATE TABLE IF NOT EXISTS guardian_admin_auth_challenges (
  id TEXT PRIMARY KEY,
  email TEXT NOT NULL CHECK (length(email) BETWEEN 3 AND 254),
  code_hash TEXT NOT NULL CHECK (length(code_hash) = 64),
  attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 5),
  expires_at INTEGER NOT NULL,
  consumed_at INTEGER,
  created_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS guardian_admin_auth_challenges_email_time_idx
  ON guardian_admin_auth_challenges(email, created_at DESC);

CREATE TABLE IF NOT EXISTS guardian_admin_sessions (
  token_hash TEXT PRIMARY KEY CHECK (length(token_hash) = 64),
  email TEXT NOT NULL,
  expires_at INTEGER NOT NULL,
  created_at INTEGER NOT NULL,
  last_seen_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS guardian_admin_sessions_expiry_idx ON guardian_admin_sessions(expires_at);

CREATE TABLE IF NOT EXISTS license_applications (
  id TEXT PRIMARY KEY,
  request_ref TEXT NOT NULL UNIQUE,
  access_token_hash TEXT NOT NULL CHECK (length(access_token_hash) = 64),
  customer_name TEXT NOT NULL CHECK (length(customer_name) BETWEEN 1 AND 120),
  customer_email TEXT NOT NULL CHECK (length(customer_email) BETWEEN 3 AND 254),
  order_ref TEXT CHECK (order_ref IS NULL OR length(order_ref) <= 120),
  request_note TEXT NOT NULL DEFAULT '' CHECK (length(request_note) <= 1000),
  status TEXT NOT NULL DEFAULT 'pending' CHECK (status IN ('pending','approved','rejected')),
  delivery_status TEXT NOT NULL DEFAULT 'pending' CHECK (delivery_status IN ('pending','available','delivered','not_applicable')),
  license_key_ciphertext TEXT,
  license_key_iv TEXT CHECK (license_key_iv IS NULL OR length(license_key_iv) <= 32),
  license_key_tag TEXT CHECK (license_key_tag IS NULL OR length(license_key_tag) <= 32),
  license_id TEXT REFERENCES licenses(id) ON DELETE SET NULL,
  admin_note TEXT NOT NULL DEFAULT '' CHECK (length(admin_note) <= 1000),
  reviewed_by TEXT,
  reviewed_at INTEGER,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,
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
CREATE INDEX IF NOT EXISTS license_applications_status_time_idx ON license_applications(status, created_at DESC);
CREATE INDEX IF NOT EXISTS license_applications_email_time_idx ON license_applications(lower(customer_email), created_at DESC);

CREATE TABLE IF NOT EXISTS guardian_update_manifests (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  channel TEXT NOT NULL CHECK (channel IN ('stable','beta','dev')),
  track TEXT NOT NULL CHECK (track IN ('FREE','PAID')),
  version_code INTEGER NOT NULL CHECK (version_code > 0),
  version_name TEXT NOT NULL CHECK (length(version_name) BETWEEN 1 AND 64),
  object_key TEXT NOT NULL UNIQUE,
  sha256 TEXT NOT NULL CHECK (length(sha256) = 64 AND sha256 NOT GLOB '*[^a-f0-9]*'),
  signer_sha256 TEXT NOT NULL CHECK (length(signer_sha256) = 64 AND signer_sha256 NOT GLOB '*[^a-f0-9]*'),
  size_bytes INTEGER NOT NULL CHECK (size_bytes BETWEEN 1 AND 104857600),
  min_supported_version_code INTEGER NOT NULL DEFAULT 1 CHECK (min_supported_version_code > 0),
  release_notes TEXT NOT NULL DEFAULT '',
  published INTEGER NOT NULL DEFAULT 0 CHECK (published IN (0,1)),
  public_to_users INTEGER NOT NULL DEFAULT 0 CHECK (public_to_users IN (0,1)),
  created_at INTEGER NOT NULL,
  published_at INTEGER,
  UNIQUE (channel, track, version_code)
);
CREATE INDEX IF NOT EXISTS guardian_update_manifests_published_idx
  ON guardian_update_manifests(channel, track, version_code DESC)
  WHERE published = 1;
