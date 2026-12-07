# 0005 Payments are simulated
**Accepted.** `PaymentGateway` is an interface with idempotent `charge` and `refund`; the shipped implementation approves tokens starting with `pay_`. A provider (Stripe, Adyen) and its webhooks are not integrated; the state machine and failure handling are already shaped for them.
