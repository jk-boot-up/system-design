# 12 Security

## What an attacker wants, and what stands in the way

| Threat | Defence | Tested |
|---|---|---|
| Steal card numbers | They never arrive here. The field is a page of the provider in a frame; the API takes only tokens; a number in the wrong field is refused and not repeated | `aCardNumberGetsNoFurtherThanTheDoor`, browser check |
| Send a false "capture.succeeded" | HMAC-SHA256 over time and body, compared in constant time; and the event must name an operation we have asked for, with the same amount | `aChangedBodyOrTimeIsRefused`, `eventsThatContradictUsAreKeptAndChangeNothing` |
| Record a webhook and send it later | The signed time may differ by five minutes at most; event ids are remembered | `aRecordedMessageGetsTooOld` |
| Use another merchant's payments | Every read and write is limited to the caller's merchant; a stranger's id gives 404, not 403, so ids cannot be probed | `theApiSaysWhatHappened` |
| Pay less by changing the price in the browser | The shop's server sets the price | `thePriceComesFromTheShopAndTheKeyFromTheOrder` |
| Withdraw the balance many times at once | Account lock | `thirtyPayoutsAtOnceNeverPayMoreThanThereIs` |
| Change the books afterwards | Append-only triggers. The application's database role should also lack `UPDATE` and `DELETE` on the ledger and not own the tables; the local stack uses one role for simplicity | `theLedgerCanOnlyGrow` |
| Steal the database | Merchant keys are stored as hashes; card tokens work only with our provider key | |
| Test stolen cards with tiny payments | Not here: rate limits belong at the edge, and fraud scoring is out of scope | |

## Keys

| Key | Made by | Stored | Rotation |
|---|---|---|---|
| Merchant key `sk_…`, 256 random bits | Operator API, shown once | SHA-256 hash | New merchant key, then remove the old one (one key for each merchant today) |
| Webhook secret | Shared with the provider | Secret store | `WEBHOOK_SECRETS` takes a list: add the new one, switch the provider, remove the old one. No event is lost |
| Provider key | Provider | Secret store | Roll the pods |
| Operator key, 24 characters at least | Platform | Secret store | Should become single sign-on with named people; a shared key cannot say who wrote off a cent |

A plain SHA-256 is right for the merchant key and would be wrong for a password. Slow hashes protect secrets that can be guessed; 256 random bits cannot.

A missing or short secret stops the service at start. A default would work in tests and be found by somebody else in production.

## The browser's part

The shop's page allows frames only from the provider (`frame-src`) and forbids being framed (`frame-ancestors 'none'`). The card page allows only the shop as its frame (`frame-ancestors`), sends the token only to the shop's origin, and ignores messages from others. Both forbid scripts from elsewhere.

## Logs

Structured, with ids and codes. Never a body, a token or a key. The parser's own error text would quote the input, so an unreadable body gets a fixed sentence.

## Known gaps

The operator is one shared key; a break of any size can be written off by one person, where a real company asks two. The local stack talks plain HTTP inside Docker; in a cluster that is the job of mutual TLS between pods. The secrets in `compose.yaml` are for this computer only.
