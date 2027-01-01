# Specification: leaderboard

The game in all examples is **Kite Harbour**, invented for this repository: a player keeps a kite in the air and collects points. A round takes from a few seconds to half an hour and ends with one score.

## 1. The problem

Show who is best, and show every player where they stand, while scores keep arriving. The first part is easy. The second is the reason why this is an interview question: *"you are 512,340th"* means counting half a million people, for everybody who asks.

## 2. What it must do

| Requirement | Detail |
|---|---|
| Take scores | one score per round; repeating a request must not count twice |
| Three boards | day, ISO week, season of 28 days, all in UTC; a score counts for all three |
| Order | higher score first; of equal scores, the one reached earlier; within the same second a fixed order by id |
| One place per player | the best score counts, worse ones are ignored |
| Head | the best 10 to 100 |
| Rank | the place of any player; exact near the top, estimated with a stated margin in the tail |
| Neighbours | up to 25 players above and below any player |
| End of a board | final places and medals for three, exactly once; still readable afterwards |
| False scores | impossible ones are set aside; moderators approve, reject and ban |

## 3. How well it must do it

| Quality | Target |
|---|---|
| Durability | an accepted score survives the crash of any process and of all Redis servers |
| Freshness | visible on every node within one second |
| Speed | head under 100 ms, rank and neighbours under 200 ms, for 99 % of the requests |
| Scale for the design | 100 million registered players, 10 million a day, 5 rounds each |
| Scale on this computer | one million players on the season board, in less than 2.2 GB of memory |
| Failure | without Redis: scores are taken and boards are shown. Without PostgreSQL: boards are shown, scores are refused and can be sent again |

## 4. What it does not do

- Points that add up over many rounds. The board ranks by the best round. [ADR 0003](adr/0003-ledger-and-outbox.md) says what would change.
- An all-time board. The sort key reaches 48.5 days ([ADR 0002](adr/0002-score-and-time-in-one-number.md)).
- Boards among friends. A friends' board has at most a few hundred names: fetch their keys and sort them when asked. No structure of this system is needed for it.
- Sign-in, payments, prizes, rate limits per client. They belong to other services or to the gateway.
- Running or replaying the game.

## 5. Invariants

These hold at every moment and are checked by tests.

1. A run is counted at most once.
2. The key of a player on a board never falls, except by a ban.
3. After the outbox is empty, every warm shard equals `board_best` for its players.
4. A shard that has lost data never answers as if it were empty.
5. The rank from the shards, the rank by counting in SQL and the place in the sorted list are the same number.
6. An estimated rank is within ε/2 (1 %) of the true rank at the time of the summary.
7. A board is closed once, with all its places or none.
8. A banned player does not come back through a late or repeated delivery.

## 6. How the requirements map to the code

| Requirement | Code | Test |
|---|---|---|
| Order and ties | `RankKey`, `Standing` | `RankKeyTest`, `RankedSkipListTest` |
| Boards by name | `BoardWindows` | `BoardWindowsTest` |
| Counting once | `ScoreService.submit` | `LeaderboardIT`: retries, twenty at the same moment |
| Delivery | `Projector` | `LeaderboardIT`: lost delivery, late note, two relays |
| Shards | `ShardStore` and both implementations | `ShardStoreContract` on each |
| Estimate | `RankSummary` | `ShardMathTest`: every one of 100,000 players |
| Filling again | `Rebuilder` | `LeaderboardIT`: Redis loses everything |
| Closing | `BoardCloser` | `LeaderboardIT`: six nodes at once, crash in the middle |
| Trust | `ScoreRule`, `SignedTokens` | `TrustTest`, `LeaderboardIT` |
| HTTP | `LeaderboardController`, `Problems` | `HttpIT` |
