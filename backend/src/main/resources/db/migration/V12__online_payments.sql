-- Online fee payment through a payment gateway (Cashfree). A family's "Pay" creates an order for exactly what is
-- due; when the gateway confirms the payment, the app records an ordinary payment and receipt for each item, with
-- no one having to check or confirm anything. An order is only ever settled after asking the gateway directly.
CREATE TABLE online_order (
    id                 BIGSERIAL PRIMARY KEY,
    -- Our id, sent to the gateway as its order_id (letters, digits, _ and -).
    order_id           VARCHAR(45)    NOT NULL UNIQUE,
    family_account_id  BIGINT         NOT NULL REFERENCES family_account (id),
    amount             NUMERIC(10, 2) NOT NULL CHECK (amount > 0),
    -- ACTIVE: waiting for payment. PAID: recorded. NEEDS_REVIEW: paid, but something couldn't be recorded (for
    -- example the fee was collected at the desk meanwhile) and the owner must refund or sort it out.
    -- FAILED: expired or cancelled without payment.
    status             VARCHAR(12)    NOT NULL DEFAULT 'ACTIVE'
                           CHECK (status IN ('ACTIVE', 'PAID', 'NEEDS_REVIEW', 'FAILED')),
    cf_order_id        VARCHAR(64),
    payment_session_id TEXT,
    cf_payment_id      VARCHAR(64),
    payment_method     VARCHAR(40),
    paid_at            TIMESTAMPTZ,
    note               VARCHAR(500),
    created_at         TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ    NOT NULL DEFAULT now()
);
CREATE INDEX idx_online_order_active ON online_order (created_at) WHERE status = 'ACTIVE';
CREATE INDEX idx_online_order_account ON online_order (family_account_id, created_at DESC);

-- What an order pays for: a fee period, or the one-time membership fee. payment is set once it is recorded.
CREATE TABLE online_order_item (
    id           BIGSERIAL PRIMARY KEY,
    order_id     BIGINT         NOT NULL REFERENCES online_order (id) ON DELETE CASCADE,
    player_id    BIGINT         NOT NULL REFERENCES player (id),
    kind         VARCHAR(10)    NOT NULL CHECK (kind IN ('FEE', 'MEMBERSHIP')),
    period_from  DATE,
    amount       NUMERIC(10, 2) NOT NULL CHECK (amount >= 0),
    payment_id   BIGINT         REFERENCES payment (id),
    created_at   TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ    NOT NULL DEFAULT now(),
    UNIQUE (order_id, player_id, kind),
    CHECK ((kind = 'FEE') = (period_from IS NOT NULL))
);
CREATE INDEX idx_online_order_item_player ON online_order_item (player_id);

-- Payments made online are recorded with their own mode.
ALTER TABLE payment ALTER COLUMN mode TYPE VARCHAR(10);
DO $$
DECLARE c text;
BEGIN
    SELECT conname INTO STRICT c FROM pg_constraint
    WHERE conrelid = 'payment'::regclass AND contype = 'c' AND pg_get_constraintdef(oid) LIKE '%mode%UPI%CASH%';
    EXECUTE format('ALTER TABLE payment DROP CONSTRAINT %I', c);
END $$;
ALTER TABLE payment ADD CONSTRAINT payment_mode_check CHECK (mode IN ('UPI', 'CASH', 'ONLINE'));

-- Same protection as every other table (see V6).
ALTER TABLE online_order ENABLE ROW LEVEL SECURITY;
ALTER TABLE online_order_item ENABLE ROW LEVEL SECURITY;
