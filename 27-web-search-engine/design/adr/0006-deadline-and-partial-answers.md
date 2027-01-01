# 0006 One deadline, and holes that are admitted

## Context
A search waits for all its shards. Some day one of them does not answer, because both copies are down, overloaded or far away.

## Options
| Option | The reader gets | Costs |
|---|---|---|
| Wait | everything, or nothing after a long time | one broken shard stops every search; waiting calls fill the root |
| Fail | an error | 1 of 500 shards down means that nothing works |
| Leave out and say nothing | a quick, wrong answer | nobody notices that pages are missing, neither readers nor operators |
| Leave out and say so | a quick answer with a note | every caller has to look at one more field |

## Decision
The root gives each search 400 ms. Three quarters of what is left go to the ranking phase, the rest to the texts. The remaining time travels with the call, and the leaf looks at it every 256 steps of its loop, so nobody computes for a caller who has gone. A shard without an answer is left out;
`partial` and `shardsAnswered` say so.

## Consequences
- Answers with holes are not cached. Otherwise a disturbance of a moment would be served for ten seconds.
- No guessing with holes: the root neither corrects a word nor relaxes the query unless all shards have answered. The missing shard may have exactly that page.
- Completeness becomes an objective with its own alert ([13](../13-observability-and-slos.md)).
- `partial` can only tell what the root knows. Once two leaves restarted together and came back with each other's address. The root then got one half of the pages twice, and the answer looked complete. Since then every call names its shard, and a leaf that holds another one refuses with 421.
- When no shard answers at all it is an error: 503.

## When to choose differently
When a hole does damage: searching for court files, medicines, or the own documents of a user. There it is better to fail and to say why.
