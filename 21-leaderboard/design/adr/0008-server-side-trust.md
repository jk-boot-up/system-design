# 0008 Runs with a signed ticket, doubtful scores are set aside

## Context

The game runs on the player's device, and the device belongs to the player. Whatever it sends can be made up. A board with obvious cheats at the top is worthless on the same day.

## Options

| Option | Good | Costs |
|---|---|---|
| Believe the client | nothing to build | the first script ruins the board |
| Sign the score inside the client | stops the curious | the key is in the client and will be found within days |
| Play the round again on the server | finds nearly everything | the game must be deterministic; computing time for every round |
| Run the game on the server | the client only sends inputs | right for shared matches, too dear for a game played alone |
| **Ticket from the server, a limit by time played, people decide on doubts** | cheap, no change to the game | patient cheats with believable scores pass |

## Decision

1. `POST /runs` gives a ticket signed by the server: run id, player, start time.
2. A new ticket makes the one before it useless, so tickets cannot be hoarded.
3. A score may be at most 1,000 + 500 × seconds since the ticket was handed out.
4. A score above that is stored as QUARANTINED and answered with 202. A moderator approves or rejects. If it is approved, it counts from the time it was reached.
5. A ban removes a player from the open boards. The shard remembers the name, so a score that is still on its way cannot bring them back.

Setting aside is better than refusing. A refusal is wrong when the game gets a new bonus and nobody changed the limit, and it tells a cheat exactly where the limit is.

## Consequences

- Each game costs two requests and two transactions instead of one.
- The run id is also the idempotency key, so retries come for free.
- The limits (`start-bonus`, `points-per-second`) are configuration and must follow the game design.
- Bans cannot be undone in this version.

## When to choose differently

With money or prizes on the board: record the inputs and play the round again for everybody who enters the top 1,000. There are few such rounds, so the computing time stays small.
