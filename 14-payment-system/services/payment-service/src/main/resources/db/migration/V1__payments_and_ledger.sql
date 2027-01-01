-- Money is BIGINT in the smallest unit of the currency. Time comes from the application, so that tests can move the clock.

CREATE TABLE merchant (
    id               uuid PRIMARY KEY,
    name             text        NOT NULL,
    api_key_hash     bytea       NOT NULL UNIQUE,          -- SHA-256 of a 256-bit random key; the key itself is shown once and never stored
    fee_bps          integer     NOT NULL CHECK (fee_bps BETWEEN 0 AND 3000),
    fee_fixed_minor  bigint      NOT NULL CHECK (fee_fixed_minor >= 0),
    created_at       timestamptz NOT NULL
);

CREATE TABLE payment (
    id                    uuid PRIMARY KEY,
    merchant_id           uuid        NOT NULL REFERENCES merchant,
    order_ref             text        NOT NULL,
    currency              char(3)     NOT NULL,
    amount_minor          bigint      NOT NULL CHECK (amount_minor > 0),
    card_token            text        NOT NULL,
    auto_capture          boolean     NOT NULL,
    status                text        NOT NULL,
    captured_minor        bigint      NOT NULL DEFAULT 0 CHECK (captured_minor >= 0),
    refunded_minor        bigint      NOT NULL DEFAULT 0 CHECK (refunded_minor >= 0),
    refund_pending_minor  bigint      NOT NULL DEFAULT 0 CHECK (refund_pending_minor >= 0),
    provider_charge_ref   text,
    decline_code          text,
    created_at            timestamptz NOT NULL,
    updated_at            timestamptz NOT NULL,
    -- The state machine keeps these true. They are repeated here so that a bug, or a person with a SQL prompt, cannot break them.
    CHECK (captured_minor <= amount_minor),
    CHECK (refunded_minor + refund_pending_minor <= captured_minor)
);
CREATE INDEX payment_by_merchant ON payment (merchant_id, id DESC);

-- What we ask the provider for. The row is written before the call and its id is the provider's idempotency key.
CREATE TABLE operation (
    id               uuid PRIMARY KEY,
    payment_id       uuid        NOT NULL REFERENCES payment,
    merchant_id      uuid        NOT NULL,
    type             text        NOT NULL CHECK (type IN ('AUTHORIZE', 'CAPTURE', 'VOID', 'REFUND')),
    amount_minor     bigint      NOT NULL CHECK (amount_minor > 0),
    currency         char(3)     NOT NULL,
    status           text        NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED')),
    idempotency_key  text,                                 -- the merchant's key; NULL for a capture that we start ourselves
    request_hash     bytea,
    provider_ref     text,
    failure_code     text,
    attempts         integer     NOT NULL DEFAULT 0,
    next_attempt_at  timestamptz,                          -- when recovery may take it; NULL: only a webhook or the report can resolve it
    created_at       timestamptz NOT NULL,
    resolved_at      timestamptz,
    resolved_by      text,
    CHECK ((status = 'PENDING') = (resolved_at IS NULL)),
    UNIQUE (merchant_id, idempotency_key)                  -- this constraint is the whole idempotency mechanism
);
CREATE INDEX operation_by_payment ON operation (payment_id);
CREATE INDEX operation_due ON operation (next_attempt_at) WHERE status = 'PENDING' AND next_attempt_at IS NOT NULL;
CREATE INDEX operation_resolved ON operation (resolved_at) WHERE status = 'SUCCEEDED' AND type IN ('CAPTURE', 'REFUND');
-- Capture and void exclude each other while either is under way.
CREATE UNIQUE INDEX operation_one_decision ON operation (payment_id) WHERE type IN ('CAPTURE', 'VOID') AND status = 'PENDING';

-- ---------------------------------------------------------------- the ledger
CREATE TABLE account (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code         text    NOT NULL UNIQUE,
    kind         text    NOT NULL CHECK (kind IN ('ASSET', 'LIABILITY', 'REVENUE', 'EXPENSE')),
    currency     char(3) NOT NULL,
    merchant_id  uuid REFERENCES merchant,
    UNIQUE (id, currency)
);

CREATE TABLE journal (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source_key   text        NOT NULL UNIQUE,              -- the same business fact is booked once
    kind         text        NOT NULL,
    payment_id   uuid,
    created_at   timestamptz NOT NULL
);
CREATE INDEX journal_by_payment ON journal (payment_id) WHERE payment_id IS NOT NULL;

CREATE TABLE journal_line (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    journal_id    bigint  NOT NULL REFERENCES journal,
    account_id    bigint  NOT NULL,
    currency      char(3) NOT NULL,
    amount_minor  bigint  NOT NULL CHECK (amount_minor <> 0),   -- debit positive, credit negative
    -- The transaction that wrote the line. Checkpoints cut the ledger by this, not by id: see balance_checkpoint.
    xid           xid8    NOT NULL DEFAULT pg_current_xact_id(),
    FOREIGN KEY (account_id, currency) REFERENCES account (id, currency)
);
CREATE INDEX journal_line_by_journal ON journal_line (journal_id);
CREATE INDEX journal_line_by_account ON journal_line (account_id, xid) INCLUDE (amount_minor);

-- Checked when the transaction commits, after all lines are in. A journal that does not add up to zero takes its whole transaction down.
CREATE FUNCTION journal_must_balance() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    jid   bigint := CASE TG_TABLE_NAME WHEN 'journal' THEN (to_jsonb(NEW) ->> 'id')::bigint ELSE (to_jsonb(NEW) ->> 'journal_id')::bigint END;
    lines integer;
    worst numeric;
BEGIN
    SELECT coalesce(sum(n), 0), coalesce(max(abs(total)), 0) INTO lines, worst
      FROM (SELECT count(*) AS n, sum(amount_minor) AS total FROM journal_line WHERE journal_id = jid GROUP BY currency) s;
    IF lines < 2 OR worst <> 0 THEN
        RAISE EXCEPTION 'journal % is not balanced: % lines, off by %', jid, lines, worst USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER journal_balanced AFTER INSERT ON journal DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION journal_must_balance();

-- A line may only join a journal of its own transaction, so a finished journal can never be extended.
CREATE FUNCTION line_joins_own_journal() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM journal WHERE id = NEW.journal_id AND xmin = pg_current_xact_id()::xid) THEN
        RAISE EXCEPTION 'journal % is closed', NEW.journal_id USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER journal_line_own BEFORE INSERT ON journal_line FOR EACH ROW EXECUTE FUNCTION line_joins_own_journal();

CREATE FUNCTION ledger_is_append_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'the ledger is append-only: book a correcting journal instead' USING ERRCODE = 'insufficient_privilege';
END $$;
CREATE TRIGGER journal_append_only BEFORE UPDATE OR DELETE OR TRUNCATE ON journal FOR EACH STATEMENT EXECUTE FUNCTION ledger_is_append_only();
CREATE TRIGGER journal_line_append_only BEFORE UPDATE OR DELETE OR TRUNCATE ON journal_line FOR EACH STATEMENT EXECUTE FUNCTION ledger_is_append_only();

-- A balance is the checkpoint plus the lines after it. "After" cannot mean a larger line id: ids are given out before the commit, so a line
-- with a small id can appear after the checkpoint was taken and would be lost for ever. The horizon is the oldest transaction that was still
-- running: everything below it is finished, everything a later commit adds is at or above it.
CREATE TABLE balance_checkpoint (
    account_id     bigint PRIMARY KEY REFERENCES account,
    balance_minor  bigint      NOT NULL,
    horizon        xid8        NOT NULL,
    taken_at       timestamptz NOT NULL
);

CREATE VIEW account_balance AS
SELECT a.id AS account_id, a.code, a.kind, a.currency, a.merchant_id,
       (coalesce(c.balance_minor, 0) + coalesce((SELECT sum(l.amount_minor) FROM journal_line l
                                                  WHERE l.account_id = a.id AND l.xid >= coalesce(c.horizon, '0'::xid8)), 0))::bigint AS balance_minor
  FROM account a LEFT JOIN balance_checkpoint c ON c.account_id = a.id;

-- ---------------------------------------------------------------- messages in and out
CREATE TABLE outbox (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id    uuid        NOT NULL,
    key         text        NOT NULL,                      -- the Kafka key: events of one payment stay in order
    type        text        NOT NULL,
    payload     text        NOT NULL,
    created_at  timestamptz NOT NULL
);
-- Rows live here for a fraction of a second. Vacuum early, or the relay wades through dead rows.
ALTER TABLE outbox SET (autovacuum_vacuum_scale_factor = 0, autovacuum_vacuum_threshold = 1000);

CREATE TABLE webhook_event (
    id            text PRIMARY KEY,                        -- the provider's event id: the second delivery finds the first
    type          text        NOT NULL,
    operation_id  uuid,
    outcome       text        NOT NULL CHECK (outcome IN ('APPLIED', 'ALREADY_KNOWN', 'CONFLICT', 'UNMATCHED')),
    payload       text        NOT NULL,
    received_at   timestamptz NOT NULL
);

-- ---------------------------------------------------------------- payouts and reconciliation
CREATE TABLE payout (
    id               uuid PRIMARY KEY,
    merchant_id      uuid        NOT NULL REFERENCES merchant,
    currency         char(3)     NOT NULL,
    amount_minor     bigint      NOT NULL CHECK (amount_minor > 0),
    idempotency_key  text        NOT NULL,
    request_hash     bytea       NOT NULL,
    created_at       timestamptz NOT NULL,
    UNIQUE (merchant_id, idempotency_key)
);

CREATE TABLE reconciliation_run (
    id           uuid PRIMARY KEY,
    report_date  date        NOT NULL,
    rows_read    integer     NOT NULL,
    rows_new     integer     NOT NULL,
    matched      integer     NOT NULL,
    repaired     integer     NOT NULL,
    breaks_new   integer     NOT NULL,
    created_at   timestamptz NOT NULL
);
CREATE INDEX reconciliation_run_by_date ON reconciliation_run (report_date);

-- Every report line that has been booked. The provider's reference is the key, so running a report again books nothing.
CREATE TABLE settlement_row (
    provider_ref   text PRIMARY KEY,
    run_id         uuid    NOT NULL REFERENCES reconciliation_run,
    operation_id   uuid REFERENCES operation,
    type           text    NOT NULL,
    gross_minor    bigint  NOT NULL,
    fee_minor      bigint  NOT NULL,
    currency       char(3) NOT NULL
);
CREATE UNIQUE INDEX settlement_row_by_operation ON settlement_row (operation_id) WHERE operation_id IS NOT NULL;

CREATE TABLE reconciliation_break (
    id              uuid PRIMARY KEY,
    run_id          uuid        NOT NULL REFERENCES reconciliation_run,
    kind            text        NOT NULL,
    subject         text        NOT NULL,                  -- the provider's reference, or our operation id when the report has no line
    operation_id    uuid,
    currency        char(3)     NOT NULL,
    suspense_minor  bigint      NOT NULL,                  -- what this break has put into suspense, signed like a ledger line
    status          text        NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'RESOLVED')),
    resolution      text,
    created_at      timestamptz NOT NULL,
    resolved_at     timestamptz,
    UNIQUE (kind, subject)
);
CREATE INDEX reconciliation_break_open ON reconciliation_break (created_at) WHERE status = 'OPEN';
