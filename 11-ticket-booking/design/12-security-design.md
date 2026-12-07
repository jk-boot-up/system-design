# 12 Security design
| Threat | Control | Residual risk |
|---|---|---|
| Seat hoarding by bots | max 6 seats per hold; one live hold per buyer per event; 120 s hold time; waiting room for hot events | real bot defence, per-IP limits, CAPTCHA at the edge (open); scalpers with many accounts |
| Double sale / double hold | seat row locks, unique partial index on live holds, unique booking per hold — enforced by the database | – |
| Paying twice | idempotency key `holdId:token`; only ACTIVE holds begin payment | provider must honour the key |
| Paying and losing the seats | seats protected while PAYING; refund when the hold is lost | a crash between charge and sale leaves a charged hold until reconciliation (open: automatic reconciliation) |
| Seeing or confirming others' holds/bookings | ownership checks on every hold and booking call | – |
| Creating events | admin user list (`booking.admin-users`) | identity is a stand-in (dev tokens behind a flag): replace with OIDC |
| Queue jumping in the waiting room | tickets from `INCR`; passes bound to user and event, expire after 10 min | pass sharing: bind to session/device (open) |
| Card data | never touched: only a provider token reaches the service | – |
