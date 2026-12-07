# 0003 At-least-once delivery
**Accepted.** Exactly-once across an external provider is impossible: a crash between "provider accepted" and "we recorded SENT" is indistinguishable from "provider never got it". We choose to re-send (a duplicate email) over losing the message, and pass the delivery id to providers that support idempotency keys (SES, Twilio do) so duplicates collapse there.
