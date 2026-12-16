-- Preserve the snapshot until the spawned entity has been bound successfully.
ALTER TABLE stored_animals ADD COLUMN pending VARCHAR(160) NULL;
