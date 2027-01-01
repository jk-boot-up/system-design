# Decision records

Each record says what was decided, what else was possible, what it costs, and when the other answer is right.

| Record | Question |
|---|---|
| [0001 A ledger of journals, balances computed](0001-ledger-of-journals.md) | Ledger or balance column? |
| [0002 The idempotency key is part of the operation](0002-key-is-part-of-the-operation.md) | Where does the key live, and what does a repeat return? |
| [0003 Write the intention, call, write the outcome](0003-intention-call-outcome.md) | How do we get an effect that happens once across two companies? |
| [0004 READ COMMITTED with row locks](0004-read-committed-with-row-locks.md) | Which isolation level? |
| [0005 Wait for the answer, listen for the webhook, trust the report](0005-answer-webhook-report.md) | Synchronous or webhook? |
| [0006 One database, an outbox to Kafka](0006-one-database-outbox-to-kafka.md) | How do others learn about it, and why is the ledger not a service? |
| [0007 Money is a whole number](0007-money-as-integers.md) | Which type holds an amount? |
| [0008 The provider's card field](0008-hosted-card-field.md) | Who sees the card number? |
