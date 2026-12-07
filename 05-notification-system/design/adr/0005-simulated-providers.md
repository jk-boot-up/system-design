# 0005 Simulated providers (a known gap)
**Accepted for version 1.** The shipped providers log the message and succeed. The `ChannelProvider` contract (retryable vs permanent exceptions, delivery id for dedup) and the failover composite are real and tested; SES/Twilio/FCM adapters are not written because they need accounts and credentials. Not claimed: any real delivery.
