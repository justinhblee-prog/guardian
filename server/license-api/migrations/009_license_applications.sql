-- Customer-submitted Guardian Pro license applications with admin approval.
CREATE TABLE IF NOT EXISTS license_applications (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  request_ref uuid NOT NULL UNIQUE DEFAULT gen_random_uuid(),
  access_token_hash char(64) NOT NULL,
  customer_name varchar(120) NOT NULL,
  customer_email varchar(254) NOT NULL,
  order_ref varchar(120),
  request_note varchar(1000) NOT NULL DEFAULT '',
  status text NOT NULL DEFAULT 'pending'
    CHECK (status IN ('pending','approved','rejected')),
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
CREATE INDEX IF NOT EXISTS license_applications_status_time_idx
  ON license_applications(status, created_at DESC);
CREATE INDEX IF NOT EXISTS license_applications_email_time_idx
  ON license_applications(lower(customer_email), created_at DESC);
