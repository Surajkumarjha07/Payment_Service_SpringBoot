-- new payments no longer set this; skipped where the column has already been removed
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.columns
               WHERE table_schema = current_schema()
                 AND table_name = 'payments'
                 AND column_name = 'idempotencyKey') THEN
        ALTER TABLE payments ALTER COLUMN "idempotencyKey" DROP NOT NULL;
    END IF;
END $$;
