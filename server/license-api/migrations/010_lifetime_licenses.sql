-- NULL expiry is the canonical representation of a lifetime license.
-- Existing dated licenses are unchanged.
ALTER TABLE licenses ALTER COLUMN expires_at DROP NOT NULL;
COMMENT ON COLUMN licenses.expires_at IS 'NULL means lifetime; non-NULL values are the license expiry timestamp.';
