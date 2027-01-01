# 0004 A late bid moves the end

## Context
With a fixed end, the best strategy is to bid in the last second, so that nobody can answer. The seller gets less, the slow and the honest lose, and all the load
arrives in the final second, when a delay is most painful.

## Options

| Option | What it costs |
|---|---|
| Fixed end | The peak at the end is as sharp as possible, and each hiccup at that moment decides an auction |
| Fixed end, no visible price in the last minutes | People stop trusting what they see |
| **Extend: any bid leaves at least 30 seconds** | The end is not known in advance. The closing job must cope with an end that moves |
| Extend, but at most N times | Whoever counts to N can snipe the last extension. The problem is back, only later |

## Decision
If a bid is accepted with less than 30 seconds left, the end becomes "now plus 30 seconds". It is set in the transaction of the bid. A leader who raises their own
maximum does not extend: rivals learn nothing that they would need time to answer.

There is no limit on the number of extensions, because the price is a limit. Each extension needs a bid that raises the price by a step. For an item at €1,000 with
steps of €25, moving from €1,000 to €2,000 takes 40 steps, so at most 40 × 30 s = 20 minutes, if both rivals wait until the very last moment each time.

## Consequences
- The closing job never plans with a remembered end. It asks the database what is over now, and PostgreSQL checks the condition again on the newest row version
  before it locks the row.
- Timers in memory were not used for the same reason: every extension would have to find and move the timer on the right node.
- The last bids spread over a longer time, which is kind to the database.

## When to choose differently
If the end must be fixed (a live show, a legal deadline), use sealed bids for the last phase. For auctions of many lots one after the other, limit the total length and
say so before the start.
