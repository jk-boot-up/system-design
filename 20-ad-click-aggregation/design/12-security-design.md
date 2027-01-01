# 12 Security design

Clicks are money, so the attacker is not somebody who breaks into a server. It is somebody who clicks: a site owner who earns a share of each click on their page, or a competitor who wants to use up a budget.

## Threats and answers

| Threat | Answer | What is left |
|---|---|---|
| Making up clicks | every link carries an impression signed with HMAC-SHA-256 (hash-based message authentication code); without the secret no click is accepted | an attacker can load the page and get real impressions |
| Using one link many times | the impression id is the idempotency key; ids are remembered for 14 minutes, an impression can be billed for 10 | – (proved by a test that waits every possible time) |
| Changing price or ad in the link | both are inside the signature; only one spelling of a token is accepted | – |
| One device clicks again and again | 3 billed clicks per device, ad and minute | many devices |
| A program that throws cookies away | address and browser stand in for the device | a program that changes both |
| Many devices behind one address | 60 billed clicks per address, ad and minute | offices and phone networks share addresses, so the limit is high |
| A farm that clicks every ad a little | the replay counts different ads per device over all partitions: more than 50 in the range and none is billed | patient farms with many devices need a model over days |
| A clock set to the future | event time is never later than the receipt, so no device can move the watermark | – |
| An advertiser reads the numbers of another | the key decides the prefix of the ad id; the answer is `404` | keys that are passed on |
| A wrong or malicious rule | a replay that changes more than 20 % is held; every run keeps before and after | changes below the limit |
| Changing counts through the report API | its database role has only `SELECT` | – |
| A redirect to a bad site | the target is built from a fixed address and the ad id; nothing in the request can change it | – |

## Personal data

A network address and a device id are personal data. The collector replaces both with the first 8 bytes of an HMAC under `PRIVACY_SECRET` before anything is stored. A plain hash would not
help: there are only about four billion IPv4 addresses (Internet Protocol version 4), and a laptop hashes all of them in minutes. The raw log is deleted after 7 days; the counts hold no person at all.
Changing the privacy secret makes old and new pseudonyms unrelated: the limits per device start at zero once, and duplicates are still found, because they use the impression id.

The user agent is stored as text, up to 120 characters, because the crawler rule needs it.

## Secrets

| Secret | Used for | Change it |
|---|---|---|
| `TOKEN_SECRETS` | signing impressions; a list | put the new one first, wait until pages with old links are gone (10 minutes is enough for billing), remove the old one |
| `PRIVACY_SECRET` | pseudonyms | at any time, see above |
| `PARTNER_KEYS`, `REPORT_KEYS` | callers | add the new key, tell the partner, remove the old one |
| database passwords | two roles: one writes, one only reads | as usual |

No service has a default for a secret: without one, or with one that is too short, it does not start. The values in the compose file are marked as local.

## Not built here

A limit on requests for each caller belongs to the edge in front of the collector. Encryption between services (TLS, transport layer security) and logins for Kafka are settings of the platform; the local stack has neither.
Detecting organised fraud needs data over weeks and a trained model; this system offers the two things such a model needs: a complete raw log and a safe way to publish corrected numbers.
