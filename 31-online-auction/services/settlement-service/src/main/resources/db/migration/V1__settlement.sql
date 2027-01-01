-- One settlement per auction: the primary key is what makes a second hand-over harmless.
CREATE TABLE settlement (
    auction_id      bigint      PRIMARY KEY,
    buyer           text        NOT NULL,
    seller          text        NOT NULL,
    amount          bigint      NOT NULL CHECK (amount > 0),
    title           text        NOT NULL,
    sold_at         timestamptz NOT NULL,
    status          text        NOT NULL CHECK (status IN ('DUE', 'PAID', 'UNPAID')),
    attempts        integer     NOT NULL DEFAULT 0,
    next_attempt_at timestamptz NOT NULL,
    charge_id       text,
    last_error      text,
    CHECK ((status = 'PAID') = (charge_id IS NOT NULL))
);
CREATE INDEX settlement_due ON settlement (next_attempt_at) WHERE status = 'DUE';

-- Stands for the memory of the payment provider, which in real life is another company's database. It survives a crash of this
-- service, as the real one would, and answers a repeated key with the earlier charge.
CREATE TABLE simulated_provider_charge (
    idempotency_key text        PRIMARY KEY,
    charge_id       text        NOT NULL,
    payer           text        NOT NULL,
    amount          bigint      NOT NULL,
    charged_at      timestamptz NOT NULL DEFAULT clock_timestamp()
);
