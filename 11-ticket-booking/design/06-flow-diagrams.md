# 06 Flow diagrams
**Hold decision for one seat row (inside the transaction)**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--flow-diagrams.dark.svg">
  <img alt="Flow diagrams diagram" src="diagrams/flow-diagrams--flow-diagrams.light.svg">
</picture>
Rows are locked `ORDER BY seat_id`, so two buyers wanting {A1, A2} and {A2, A1} acquire in the same order and can never deadlock (N2). Expiry is data: an expired hold counts as free everywhere without any job (the sweeper only tidies).
**Confirm decision**: only an ACTIVE hold may begin payment (`PAYMENT_IN_PROGRESS` otherwise); a CONFIRMED hold returns its booking (idempotent); EXPIRED or RELEASED → 410.
**Why payment is outside the transaction**: a held row lock across a network call would block other buyers and a slow provider would exhaust connections; the PAYING state with extended expiry protects the seats instead.
