-- The owner can mark a flagged online payment (NEEDS_REVIEW) as sorted, once it was refunded in Cashfree or
-- recorded by hand. It then leaves the "needs attention" list but stays in the history.
ALTER TABLE online_order DROP CONSTRAINT IF EXISTS online_order_status_check;
ALTER TABLE online_order ADD CONSTRAINT online_order_status_check
    CHECK (status IN ('ACTIVE', 'PAID', 'NEEDS_REVIEW', 'RESOLVED', 'FAILED'));
ALTER TABLE online_order ADD COLUMN resolved_at TIMESTAMPTZ;
