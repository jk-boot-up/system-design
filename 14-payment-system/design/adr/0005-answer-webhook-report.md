# ADR 0005: Wait for the answer, listen for the webhook, trust the report

## Context

The provider can tell us an outcome in three ways: in the answer to the call, by webhook, and in the daily settlement report. Shops want to know at once. Some outcomes are known only later.

## Options

| Option | The shopper sees | Weak point |
|---|---|---|
| Only the synchronous answer | The result in about a second | A lost answer stays lost |
| Only webhooks: accept the order, answer 202 always | "Being confirmed" for every order | Every shop has to build the asynchronous path even for the usual case. A lost webhook stays lost |
| Asking again until it is known (polling) | The result, a little later | Load on both sides, and when do you give up? |
| **Synchronous with a limit of 2 s, then recovery and webhooks, then the report** | The result at once in the usual case, 202 otherwise | Four sources that must not contradict each other in our books |

## Decision

All of them, through one door. `OutcomeApplier.apply` takes the payment's lock and applies an outcome only to a `PENDING` operation. The first source wins, the others change nothing.

Webhooks are read as facts about an operation ("capture C succeeded"), never as a new status of the payment. This is what makes their order irrelevant: a fact about a resolved operation has no effect, whenever it comes. The inbox and the effect are one transaction, so an event whose processing failed is not remembered and will be delivered again.

A source that says the opposite of what is stored changes nothing. It is a `CONFLICT`, kept and alarmed.

## Consequences

- No sequence numbers, no buffer for events that came too early, no "last writer wins".
- Each source covers the failure of the one before. The share of outcomes by source is a metric, and a shift from `api` to `recovery` shows a provider getting worse.
- The event is processed inside the webhook request: a few statements, some milliseconds. If handling ever becomes slow, storing first and processing later is the next step.
- The report is the last word on what the bank receives, and therefore the only source that may book money that we cannot explain, into suspense.

## When to choose differently

For payment methods that are slow by nature (bank transfer, direct debit) start with the webhook and do not wait at all. If a provider's webhook carries only "something changed, come and look", fetch the state and apply that. If events must be handled strictly in order because each one is a difference ("add 5"), you need sequence numbers and a buffer; prefer to change the event.
