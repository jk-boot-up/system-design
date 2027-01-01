# 05 Sequences

## A payment, authorized and captured

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-payment-authorized-and-captured.dark.svg">
  <img alt="A payment, authorized and captured diagram" src="diagrams/sequence-diagrams--a-payment-authorized-and-captured.light.svg">
</picture>

The capture is written down in the same transaction that records the authorization. If the process dies between the two calls, the capture is already on the list of open work.

## The answer is lost

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--the-answer-is-lost.dark.svg">
  <img alt="The answer is lost diagram" src="diagrams/sequence-diagrams--the-answer-is-lost.light.svg">
</picture>

## The same key twice at the same moment

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--the-same-key-twice-at-the-same-moment.dark.svg">
  <img alt="The same key twice at the same moment diagram" src="diagrams/sequence-diagrams--the-same-key-twice-at-the-same-moment.light.svg">
</picture>

## A webhook overtakes the answer

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-webhook-overtakes-the-answer.dark.svg">
  <img alt="A webhook overtakes the answer diagram" src="diagrams/sequence-diagrams--a-webhook-overtakes-the-answer.light.svg">
</picture>

## The daily report repairs a payment

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--the-daily-report-repairs-a-payment.dark.svg">
  <img alt="The daily report repairs a payment diagram" src="diagrams/sequence-diagrams--the-daily-report-repairs-a-payment.light.svg">
</picture>

## Which picture for which question

The first two show why an operation is stored before the call: in both, everything needed to go on is in PostgreSQL at every moment. The third shows that the unique index, and not a check in the program, keeps two presses apart. The fourth and fifth show late sources of the truth; they end in the same transaction as the normal answer, so no order of arrival needs special code.
