-- Product access is not a separately configurable permission.
-- A device is PAID only while it has a valid, active license; otherwise it is FREE.
-- Keep the product catalog and product_id foreign key for existing license records,
-- but remove the global switch that could disable every customer's paid license.
ALTER TABLE products DROP COLUMN IF EXISTS active;
