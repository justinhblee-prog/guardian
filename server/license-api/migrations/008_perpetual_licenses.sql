-- Allow administrator-issued perpetual licenses. A NULL expiry means no license expiry.
ALTER TABLE licenses ALTER COLUMN expires_at DROP NOT NULL;
