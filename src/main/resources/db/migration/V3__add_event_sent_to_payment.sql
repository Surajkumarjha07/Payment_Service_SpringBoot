-- false while payment-settled still has to be sent; TRUE for rows that existed before this
ALTER TABLE payments ADD COLUMN "eventSent" BOOLEAN NOT NULL DEFAULT TRUE;
