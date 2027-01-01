-- Everything here is a projection of the event feed: it can be thrown away and built again from event 1.
-- The table "leadership" in the same database belongs to the matching engines and is not touched here.

CREATE TABLE feed_position (
  only_row   boolean PRIMARY KEY DEFAULT true CHECK (only_row),
  next_event bigint NOT NULL
);
INSERT INTO feed_position (next_event) VALUES (1);

CREATE TABLE orders (
  id              bigint PRIMARY KEY,               -- the sequence number of the command that made it
  account         int NOT NULL,
  client_order_id int NOT NULL,
  symbol          smallint NOT NULL,
  side            smallint NOT NULL,                -- 1 buy, 2 sell
  price           int NOT NULL,                     -- cents
  quantity        int NOT NULL,
  open            int NOT NULL CHECK (open >= 0),
  filled          int NOT NULL DEFAULT 0,
  filled_value    bigint NOT NULL DEFAULT 0,        -- cents; divided by filled it is the average price
  status          text NOT NULL,
  reason          text,
  created_at      timestamptz NOT NULL,
  updated_at      timestamptz NOT NULL
) WITH (fillfactor = 80);                           -- room on the page, so that a fill updates the row in place
CREATE INDEX orders_of_account ON orders (account, id DESC);
CREATE INDEX open_orders ON orders (account) WHERE status = 'OPEN';

CREATE TABLE trades (
  event_seq  bigint PRIMARY KEY,
  symbol     smallint NOT NULL,
  price      int NOT NULL,
  quantity   int NOT NULL,
  taker_side smallint NOT NULL,
  taker_order bigint NOT NULL,
  maker_order bigint NOT NULL,
  taker      int NOT NULL,
  maker      int NOT NULL,
  at         timestamptz NOT NULL
);
CREATE INDEX trades_of_symbol ON trades (symbol, event_seq DESC);

CREATE TABLE candles (                              -- one-minute bars; longer ones are computed from them
  symbol    smallint NOT NULL,
  minute    timestamptz NOT NULL,
  open      int NOT NULL,
  high      int NOT NULL,
  low       int NOT NULL,
  close     int NOT NULL,
  volume    bigint NOT NULL,
  trades    int NOT NULL,
  PRIMARY KEY (symbol, minute)
);

CREATE TABLE book_levels (                          -- the public order book, so that a gateway can start without reading history
  symbol   smallint NOT NULL,
  side     smallint NOT NULL,
  price    int NOT NULL,
  quantity int NOT NULL,
  orders   int NOT NULL,
  PRIMARY KEY (symbol, side, price)
);

CREATE TABLE balances (                             -- symbol -1 is money in cents
  account int NOT NULL,
  symbol  smallint NOT NULL,
  amount  bigint NOT NULL,
  PRIMARY KEY (account, symbol)
);

CREATE TABLE market_state (
  symbol     smallint PRIMARY KEY,
  last_price int NOT NULL,
  halted     boolean NOT NULL
);
