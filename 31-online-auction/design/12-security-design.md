# 12 Security design

What is worth attacking here: the leader's maximum, the order of the bids, the end, and the payment.

| Threat | Answer in this system | What remains |
|---|---|---|
| Reading the leader's maximum | Not in `AuctionView`, so not in events, Redis or the live view. The API shows it to the leader only. Tests search every public answer for it | Anyone with access to the database can read it. In production: separate roles, and access is logged |
| Feeling for the maximum with small bids | Each probe is a binding bid of at least one step | A determined rival with money can do it. That is part of this form of auction |
| Bidding in someone else's name | Signed token with an expiry, compared in constant time | A real login is needed in production |
| A false time | There is no time field; unknown fields are refused | – |
| Sellers who raise their own price | Their own account is refused by the rules and by a constraint in the database | A second account. Signs to look for: always bids on one seller, never wins, bids fall just below the maximum |
| Following a person through auctions | Aliases are an HMAC over auction and person, so they differ from auction to auction | – |
| Ordering a false payment | The hand-over is signed over time and body. The network policy lets only the auction service in | Whoever has the secret can sign. Rotate it; for a short time accept both values |
| Playing an old order again | Five minutes of validity, and the auction's number as the primary key | – |
| Paying twice | One key per sale at the provider | Depends on the provider keeping keys for longer than our retries last |
| Flooding one auction | At most 2,000 waiting bids per node and auction; early refusal without a lock; a rate limit at the ingress | Many addresses at once need protection in front of the cluster |
| Holding many live streams open | 5,000 per node, 503 beyond; streams of people who left end at the next heartbeat | – |
| Injection | Every value is a parameter of a prepared statement. The page writes text nodes, never HTML | – |
| Development tokens in production | Off by default. The Kubernetes files do not mention them | Somebody could switch them on; an alert on use of this path helps |

## Secrets

Both secrets need 32 characters, or the service does not start. The values in `compose.yaml` are for this computer only. In Kubernetes they come from secrets that the platform creates, and they are not in the repository.

## Personal data

The system stores a user name, bids and notices. Bids are records of a contract, so they are kept as long as the law says. When someone leaves, their name can be replaced by a random one in `auction`, `bid`, `notice` and `settlement`, without
changing any result, because the rules compare names only for equality.

## The containers

They run as an ordinary user, with a read-only file system, without extra rights and without a token for the cluster. The images are scanned in the workflow. Compose publishes its ports on 127.0.0.1 only.
