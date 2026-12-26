-- creates the table as it was before V2; databases already baselined at version 1 never run this
CREATE TABLE IF NOT EXISTS payments (
    id                    BIGSERIAL PRIMARY KEY,
    "paymentId"           VARCHAR(255) UNIQUE,
    "orderId"             VARCHAR(255) NOT NULL UNIQUE,
    "rideId"              VARCHAR(255) NOT NULL UNIQUE,
    "captainId"           VARCHAR(255) NOT NULL,
    "userId"              VARCHAR(255) NOT NULL,
    "total_amount"        DOUBLE PRECISION NOT NULL,
    "captain_commission"  DOUBLE PRECISION NOT NULL,
    "platform_commission" DOUBLE PRECISION NOT NULL,
    status                VARCHAR(20) NOT NULL DEFAULT 'pending'
);
