-- Seed the Guardian Pro product required by D1 license issuance.
-- Idempotent and safe to apply to an empty staging database.
INSERT INTO products(id,code,name,entitlement,active,created_at)
VALUES('guardian-pro','guardian-pro','Guardian Pro','pro',1,0)
ON CONFLICT(code) DO NOTHING;
