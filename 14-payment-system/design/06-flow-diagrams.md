# 06 Flows

## A request with a key

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--a-request-with-a-key.dark.svg">
  <img alt="A request with a key diagram" src="diagrams/flow-diagrams--a-request-with-a-key.light.svg">
</picture>

The second look under the lock matters. Two equal refunds arrive together; the slower one waits for the lock, and by then the payment is fully refunded. Without the second look it would be told "nothing left to refund" although its own refund has just succeeded.

## Recovery of one operation

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--recovery-of-one-operation.dark.svg">
  <img alt="Recovery of one operation diagram" src="diagrams/flow-diagrams--recovery-of-one-operation.light.svg">
</picture>

With a base of 2 seconds and a cap of 10 minutes the pauses are at most 2, 4, 8, … 512, 600, 600 seconds: eleven pauses, at most 1,022 + 1,200 = 2,222 seconds, about 37 minutes, before an operation is parked.

## One row of the settlement report

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--one-row-of-the-settlement-report.dark.svg">
  <img alt="One row of the settlement report diagram" src="diagrams/flow-diagrams--one-row-of-the-settlement-report.light.svg">
</picture>

What we booked and the report lacks becomes `MISSING_AT_PROVIDER`. It books nothing and closes by itself when a later report has the row.
