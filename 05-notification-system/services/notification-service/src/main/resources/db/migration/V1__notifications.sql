-- Notification system: preferences, templates, notifications, and one delivery row per (notification, channel).
-- The deliveries table IS the work queue (transactional outbox): creating a notification and enqueuing its deliveries is one transaction,
-- so a notification is never accepted without its deliveries, and workers claim rows with FOR UPDATE SKIP LOCKED.

CREATE TABLE preferences (
    user_id        text PRIMARY KEY,
    email          text,
    phone          text,
    push_token     text,
    email_enabled  boolean NOT NULL DEFAULT true,
    sms_enabled    boolean NOT NULL DEFAULT true,
    push_enabled   boolean NOT NULL DEFAULT true,
    quiet_start    time,
    quiet_end      time,
    time_zone      text NOT NULL DEFAULT 'UTC',
    opted_out      text[] NOT NULL DEFAULT '{}',          -- template names the user never wants
    updated_at     timestamptz NOT NULL
);

CREATE TABLE templates (
    name       text NOT NULL,
    channel    text NOT NULL CHECK (channel IN ('EMAIL','SMS','PUSH')),
    subject    text NOT NULL DEFAULT '',
    body       text NOT NULL,
    PRIMARY KEY (name, channel)
);

CREATE TABLE notifications (
    id               uuid PRIMARY KEY,
    user_id          text NOT NULL,
    template         text NOT NULL,
    params           jsonb NOT NULL,
    priority         text NOT NULL CHECK (priority IN ('NORMAL','CRITICAL')),
    idempotency_key  text NOT NULL UNIQUE,
    request_hash     text NOT NULL,
    created_at       timestamptz NOT NULL
);

CREATE TABLE deliveries (
    id                   uuid PRIMARY KEY,
    notification_id      uuid NOT NULL REFERENCES notifications (id),
    user_id              text NOT NULL,
    channel              text NOT NULL CHECK (channel IN ('EMAIL','SMS','PUSH')),
    priority             text NOT NULL,
    address              text,
    subject              text NOT NULL DEFAULT '',
    body                 text NOT NULL DEFAULT '',
    status               text NOT NULL CHECK (status IN ('PENDING','SENDING','SENT','FAILED','DEAD','SUPPRESSED')),
    reason               text,                               -- why SUPPRESSED / last error
    attempts             int NOT NULL DEFAULT 0,
    next_attempt_at      timestamptz NOT NULL,
    locked_until         timestamptz,
    provider             text,
    provider_message_id  text,
    created_at           timestamptz NOT NULL,
    sent_at              timestamptz,
    UNIQUE (notification_id, channel)
);
-- The dispatcher's query: due PENDING rows and expired SENDING leases, oldest first.
CREATE INDEX deliveries_due ON deliveries (next_attempt_at) WHERE status IN ('PENDING','SENDING');
-- The per-user rate limit and the status API.
CREATE INDEX deliveries_user_channel ON deliveries (user_id, channel, created_at);

INSERT INTO templates (name, channel, subject, body) VALUES
 ('order-shipped', 'EMAIL', 'Your order {{order_id}} has shipped', '<p>Hi {{name}}, your order <b>{{order_id}}</b> is on its way.</p>'),
 ('order-shipped', 'SMS',   '', 'Hi {{name}}, order {{order_id}} has shipped.'),
 ('order-shipped', 'PUSH',  'Order shipped', 'Order {{order_id}} is on its way'),
 ('password-reset', 'EMAIL', 'Reset your password', '<p>Use code <b>{{code}}</b> to reset your password. It expires in 15 minutes.</p>'),
 ('password-reset', 'SMS',   '', 'Your reset code is {{code}}');
