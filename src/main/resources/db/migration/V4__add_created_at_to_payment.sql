-- lets the Razorpay check skip old, abandoned payments
ALTER TABLE payments ADD COLUMN "createdAt" TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now();
