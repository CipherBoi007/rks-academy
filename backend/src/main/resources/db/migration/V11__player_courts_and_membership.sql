-- 1. Courts belong to players, not batches. A batch can use every court at once, and each player trains on their
--    own court. Existing players keep the court of their current batch.
ALTER TABLE player ADD COLUMN court_id BIGINT REFERENCES court (id);
UPDATE player p SET court_id = b.court_id FROM batch b WHERE b.id = p.batch_id;
ALTER TABLE player ALTER COLUMN court_id SET NOT NULL;
CREATE INDEX idx_player_court ON player (court_id) WHERE active;

DROP INDEX idx_batch_court;
ALTER TABLE batch DROP COLUMN court_id;
-- Batches mix levels; each player still has their own level.
ALTER TABLE batch DROP COLUMN level;

-- 2. Lifetime membership. Members-only plans (adults) cost less, after a one-time membership fee set in the fee
--    rules. A player's membership is NONE until they join a members-only plan, then DUE or PAID for life:
--    moving to a regular plan and back never charges the fee again.
ALTER TABLE fee_plan ADD COLUMN members_only BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE fee_policy ADD COLUMN membership_fee NUMERIC(10, 2) NOT NULL DEFAULT 0 CHECK (membership_fee >= 0);
ALTER TABLE player ADD COLUMN membership VARCHAR(4) NOT NULL DEFAULT 'NONE'
    CHECK (membership IN ('NONE', 'DUE', 'PAID'));

-- 3. The membership fee is collected as its own payment with its own receipt. It covers no fee period.
ALTER TABLE payment ADD COLUMN kind VARCHAR(10) NOT NULL DEFAULT 'FEE' CHECK (kind IN ('FEE', 'MEMBERSHIP'));
ALTER TABLE payment ADD COLUMN membership_fee NUMERIC(10, 2) NOT NULL DEFAULT 0;
ALTER TABLE payment ALTER COLUMN period_from DROP NOT NULL;
ALTER TABLE payment ALTER COLUMN period_to DROP NOT NULL;
DO $$
DECLARE c text;
BEGIN
    SELECT conname INTO STRICT c FROM pg_constraint
    WHERE conrelid = 'payment'::regclass AND pg_get_constraintdef(oid) LIKE '%plan_amount - sibling_discount%';
    EXECUTE format('ALTER TABLE payment DROP CONSTRAINT %I', c);
END $$;
ALTER TABLE payment ADD CONSTRAINT payment_amount_adds_up
    CHECK (amount = plan_amount - sibling_discount + late_fee + registration_fee + membership_fee + adjustment);
ALTER TABLE payment ADD CONSTRAINT payment_period_matches_kind
    CHECK ((kind = 'FEE') = (period_from IS NOT NULL AND period_to IS NOT NULL));
-- At most one live membership payment per player.
CREATE UNIQUE INDEX uq_payment_membership ON payment (player_id) WHERE kind = 'MEMBERSHIP' AND voided_at IS NULL;

-- 4. A family's UPI payment report can include the membership fee as its own item.
ALTER TABLE payment_report_item ADD COLUMN kind VARCHAR(10) NOT NULL DEFAULT 'FEE'
    CHECK (kind IN ('FEE', 'MEMBERSHIP'));
ALTER TABLE payment_report_item ALTER COLUMN period_from DROP NOT NULL;
ALTER TABLE payment_report_item DROP CONSTRAINT payment_report_item_report_id_player_id_key;
ALTER TABLE payment_report_item ADD CONSTRAINT uq_payment_report_item UNIQUE (report_id, player_id, kind);
ALTER TABLE payment_report_item ADD CONSTRAINT payment_report_item_period_matches_kind
    CHECK ((kind = 'FEE') = (period_from IS NOT NULL));
