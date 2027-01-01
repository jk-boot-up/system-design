# 0003 An open auction with a secret maximum

## Context
The form of the auction decides how many bids the system gets, what it must keep secret, and whether people trust it.

## Options

| Form | Bids per person | What it costs |
|---|---|---|
| Open, bid by bid | Many: each small step is a request | The most load. Only people who can sit in front of the screen can win |
| **Open price, secret maximum (proxy)** | Few | One secret to guard. The rules are harder: ties, own raises, the reserve |
| Sealed, the highest pays their own bid | One | No live updates needed. But bidders must guess what others will pay, and sellers often get less |
| Sealed, the highest pays the second price | One | Honest bidding is the best strategy, but nobody can check the second price, so people must trust the house |
| Falling price (Dutch) | One, all in the same second | The highest peak of all: the first click wins |

## Decision
The price is public and rises. Each bidder gives a maximum, and the service bids for them, one step above the next best. The result is close to a sealed
auction with the second price, but everybody can watch it happen.

On a tie the earlier bid keeps the lead. The step grows with the price, from €0.50 below €10 to €100 from €10,000. A hidden reserve is possible: once a maximum reaches it, the
price jumps to it.

## Consequences
- The maximum is the most valuable secret in the system. It is in no event, log line, history or message between nodes. Only the leader sees it.
- A rival can still feel for the maximum with small bids. Each probe is a binding bid, so it is not free.
- Two people with high maximums finish in two requests what would be fifty requests bid by bid.

## When to choose differently
Sealed bids fit public contracts and land, where bidders must not see each other and there is no hurry. In this design that means: hide the price until the end
and leave out the live part. A falling price fits goods that spoil. There, the first bid ends the auction, and the row lock is all you need.
