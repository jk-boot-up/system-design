# 10 Event catalogue

| Event | From, to | Way | Guarantee |
|---|---|---|---|
| `settlement` | Ending → settlement service | Outbox, signed HTTP | At least once; the receiver makes it once |
| `notice` | Bid or ending → `notice` table | Outbox | At least once; only a higher number replaces |
| `auction:live:<id>` | Node → nodes with viewers | Redis publish/subscribe | None; repaired by the re-read |
| `clock`, `price`, `ended` | Node → browser | Server-sent events | The newest state always arrives; states in between may be left out |

**settlement**, key: the auction's number

```json
{"auctionId": 42, "buyer": "chen", "seller": "seller-sofia", "amount": 12500, "title": "Brass telescope", "soldAt": "2026-12-07T12:00:25Z"}
```

**notice**, key: auction, number, kind, person. Kinds are `OUTBID`, `WON`, `ITEM_SOLD` and `ITEM_UNSOLD`

```json
{"user": "asha", "auctionId": 42, "kind": "OUTBID", "seq": 3, "price": 12500}
```

An `OUTBID` notice is thrown away at delivery if that person leads again. A batch writes at most one per person.

**auction:live:42** is an `AuctionView`: the public state plus the leader's name for the nodes. It has no field for the maximum.

New fields may be added to these messages after all readers accept them. Both services refuse unknown fields, so the reader is always deployed first. That is stricter than usual and wanted where money is concerned.
