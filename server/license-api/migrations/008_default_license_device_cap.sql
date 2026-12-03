-- New Guardian licenses support three devices unless an admin selects another cap.
ALTER TABLE licenses ALTER COLUMN max_devices SET DEFAULT 3;
