-- new payments no longer set this; existing values are kept
ALTER TABLE payments ALTER COLUMN "idempotencyKey" DROP NOT NULL;
