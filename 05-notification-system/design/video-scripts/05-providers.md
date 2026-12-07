# 5. Providers, failover and what is simulated

Length: about 5 minutes (about 650 words). Checked against: [ADR 0005](../adr/0005-simulated-providers.md), `delivery/ChannelProvider.java`, `FailoverProvider.java`, `LoggingProviders.java`, [15 runbooks](../15-runbooks.md), [STATUS](../../STATUS.md).
Acronyms spelled out: SES (Simple Email Service), FCM (Firebase Cloud Messaging), SMS, API.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. The last step of the system is the one outside it: a provider that really sends the message. This video is about that boundary, and what is real on our side of it.

## Scene 2: The contract (90 s)
**On screen:** interface `ChannelProvider`: `send(delivery) → provider message id`; throws `RetryableException` or `PermanentException`; receives the delivery id for deduplication.
**Narration:** Every provider follows one small contract. It gets a delivery, and returns the provider's message identifier. If it fails, it must say which kind: retryable, or permanent. And it receives the delivery identifier, so providers that can remove duplicates can do so. [pause] The dispatcher knows nothing else. A new provider is a new class.

## Scene 3: Failover (90 s)
**On screen:** FailoverProvider: provider A fails retryably → try provider B → success recorded with `provider = B`. A permanent failure is not tried elsewhere.
**Narration:** A channel can have more than one provider. The failover provider tries the first. If it fails in a retryable way, it tries the next. The delivery records which provider finally accepted it. A permanent failure, like a bad address, is not tried elsewhere. Another provider would fail too.

## Scene 4: What is simulated (80 s)
**On screen:** `LoggingProviders` writes `would send email to u-42` and returns a fake id; adapters for SES, Twilio, FCM: not written.
**Narration:** Here is what is not real. The providers that ship only write a line to the log, and return a made up identifier. The adapters for a real email service, a real text message service, and real push, are not written. They need accounts and credentials. [pause] Everything on our side is real and tested: the contract, the retry rules, the failover, the queue. So nothing here claims that a real message was delivered.

## Scene 5: Operating it (70 s)
**On screen:** runbook cards: queue growing → check dispatcher count and provider errors; many `DEAD` → read reasons, fix, requeue; `dispatcher-enabled=false` for API-only pods.
**Narration:** For operations there are runbooks. A growing queue means the dispatchers are behind or a provider is failing. Many dead deliveries mean reading the reasons, fixing the cause, and requeueing. And for sizing, a setting can turn the dispatcher off in some pods, so the pods that take requests and the pods that send can scale on their own.

## Scene 6: What comes next (40 s)
**On screen:** list: template management API, scheduled sends, digests, delivery receipts, per-provider circuit breaker, Kafka at scale, load test.
**Narration:** The open list is honest. A template management interface. Scheduled sends. Digests. Delivery receipts from providers. A circuit breaker for each provider. A broker at higher scale. And a load test.

## Scene 7: Closing (15 s)
**Narration:** A small contract, a failover, and a clear line between real and simulated. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
