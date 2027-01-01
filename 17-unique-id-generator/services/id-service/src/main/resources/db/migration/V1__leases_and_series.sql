-- One row for each of the 1024 worker numbers that fit into ten bits. The rows are made once; a lease only changes them.
CREATE TABLE worker_lease (
    worker_id      smallint PRIMARY KEY CHECK (worker_id BETWEEN 0 AND 1023),
    epoch          bigint   NOT NULL DEFAULT 0,       -- grows with every new holder; a late message of an old holder changes nothing
    owner          text,                              -- for people who look at the table; no decision depends on it
    reserved_until bigint   NOT NULL DEFAULT 0,       -- Unix milliseconds, exclusive: no identifier of this number has a time at or after it
    changed_at     timestamptz NOT NULL DEFAULT now()
) WITH (fillfactor = 50);                             -- room for the new row version on the same page: renewals stay index-free (HOT) updates

INSERT INTO worker_lease (worker_id) SELECT generate_series(0, 1023);

-- One row for each number series. The row is the lock and the counter.
CREATE TABLE number_series (
    tag        text   PRIMARY KEY CHECK (tag ~ '^[a-z][a-z0-9-]{0,39}$'),
    next_value bigint NOT NULL CHECK (next_value > 0),
    changed_at timestamptz NOT NULL DEFAULT now()
) WITH (fillfactor = 50);
