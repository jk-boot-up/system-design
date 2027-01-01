# 10 Event catalogue

## `clicks.raw`

One record for each click that a collector accepted. Written by the collectors, read by the aggregator and by replays. Kept for 7 days, never changed.

| Part | Value |
|---|---|
| Key | the ad id, for people who look at the topic; the partition is set by the collector and not derived from the key |
| Partition | `(hash(adId) + part) mod partitions`, where `part` is 0, or `hash(device) mod splits` for a split ad |
| Timestamp | the time of receipt, so that a time can be turned into an offset |
| Value | JSON, below |

```json
{"clickId": "6f1c…", "adId": "acme.shoes", "device": "9b1f0c55a1d27e60", "ip": "04ac2f7718be9d31", "agent": "Mozilla/5.0 …",
 "issuedAt": 1769853595000, "clickedAt": 1769853600000, "receivedAt": 1769853600120, "priceMicros": 250000}
```

`clickId` is the id of the impression. `clickedAt` is what the device claims; readers must use the smaller of it and `receivedAt`. Fields may be added; readers ignore what they do not
know. A record that cannot be read is stored in `poison_record` and does not stop the partition.

**Guarantee.** At least once: a retry of an app, a second tap or a spill file that is sent again can write a click twice. Readers remove copies by `clickId`; all copies are on the same partition.

## `ad-splits`

The newest split history of each ad that was ever hot. One partition, compacted by ad id. Written by the worker that owns the ad's home partition, read in full by all workers and collectors.

```json
{"adId": "acme.shoes", "versions": [{"from": 1769853610000, "splits": 4}, {"from": 1769853910000, "splits": 8}]}
```

`from` is compared with the time the *impression* was issued. It lies 10 seconds in the future when the record is written, so every collector has read it before it applies. The record holds the whole
recent history, because compaction keeps only the newest record of a key.
