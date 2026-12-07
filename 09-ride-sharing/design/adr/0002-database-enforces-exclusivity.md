# 0002 The database enforces "one active trip per driver / rider"
**Accepted.** Application checks ("is the driver free?") race. A partial unique index is atomic, needs no distributed lock, and fails the loser immediately, which then tries the next candidate. Also makes bugs in the service layer unable to double-book.
