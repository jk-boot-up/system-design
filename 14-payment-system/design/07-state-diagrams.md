# 07 States

## A payment

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-payment.dark.svg">
  <img alt="A payment diagram" src="diagrams/state-diagrams--a-payment.light.svg">
</picture>

A timeout is not an arrow. It changes nothing, because we have learned nothing. A refund that is under way does not change the state either; its amount is in `refund_pending_minor`, so several can run side by side.

## An operation

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--an-operation.dark.svg">
  <img alt="An operation diagram" src="diagrams/state-diagrams--an-operation.light.svg">
</picture>

Parked is still `PENDING` in the table, with an empty `next_attempt_at`. It is not a failure.

## A break

`OPEN` until a person resolves it with a target account and a note, or until the missing row arrives in a later report. Then `RESOLVED`, for good.
