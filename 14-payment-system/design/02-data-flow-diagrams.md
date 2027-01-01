# 02 Data flow

## Where the card number goes

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--where-the-card-number-goes.dark.svg">
  <img alt="Where the card number goes diagram" src="diagrams/data-flow-diagrams--where-the-card-number-goes.light.svg">
</picture>

The number exists in the frame and at the provider. The browser's same-origin rule keeps the shop's own script out of the frame. The payment service accepts only values that look like a token; a card number in that field is refused with `422`, is not repeated in the error text and does not reach the log or the database. This keeps the shop and us out of most of the card industry's audit rules (PCI DSS, the Payment Card Industry Data Security Standard).

## Where facts about money go

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--where-facts-about-money-go.dark.svg">
  <img alt="Where facts about money go diagram" src="diagrams/data-flow-diagrams--where-facts-about-money-go.light.svg">
</picture>

## Data by sensitivity

| Data | Where it is | How it is kept |
|---|---|---|
| Card number, security code | Provider only | Never here |
| Card token | `payment.card_token` | Useless without our provider key |
| Merchant API key | Merchant's server | Here only its SHA-256 hash |
| Webhook secret, provider key, operator key | Secret store, process memory | Environment from the platform; the start fails without them |
| Journals | PostgreSQL | Kept ten years, append-only |
| Events | Kafka, 7 days | No card data and no names; order reference and amounts |
