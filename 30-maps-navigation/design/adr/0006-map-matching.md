# 0006 Match whole series of positions with a hidden Markov model

## Context
A phone is wrong by about ten metres, and parallel streets are often thirty metres apart. A wrong road means a jam on the wrong road.

## Options
Share of 3,503 positions put on the true road and direction, with 10 m noise:

| Option | Right | Costs |
|---|---|---|
| Nearest road | 43.5 % | One lookup. It cannot tell the direction of a two-way street, which alone halves the result |
| Nearest road with matching heading | not measured | Needs a heading, which is noise at walking speed: exactly in a jam |
| **Hidden Markov model over a short series** | 91.6 % | Up to eight small searches per position, and a delay of a few positions |
| The same over the whole trip | not measured | Best quality, but the result comes after the trip, when the jam is history |

## Decision
Each position gets up to eight candidate roads within 45 m. A candidate far from the position is unlikely; a step whose way along the roads is much longer than the straight line is unlikely
too, and one faster than 60 m/s is impossible. Viterbi's algorithm keeps the best history per candidate. A window of nine positions slides along; the newest two are held back, because the
next position often corrects them.

## Consequences
- With a position every two seconds, an observation leaves the matcher about ten seconds after it happened.
- A car in a jam is reported while it is still on the road. Waiting for it to leave would report a jam only when it dissolves.
- The noise of a standing car must cancel, so movements along a road are added with their sign.
- The matcher's memory is not saved. After a crash it is empty, and each vehicle needs nine positions, about 18 seconds, to be heard again.

## When to choose differently
For billing by road (tolls), match the whole trip afterwards, with the heading and speed that the chip reports. For a railway, the nearest track in the timetable's direction is enough.
