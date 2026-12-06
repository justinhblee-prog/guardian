-- Perpetual PRO licenses have no calendar expiry. Short-lived signed device
-- entitlements continue to expire and refresh independently.
ALTER TABLE licenses ALTER COLUMN expires_at DROP NOT NULL;
