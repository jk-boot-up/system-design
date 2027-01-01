# 0005 Limits for each block instead of a list of stop words

## Context
"The" is in nearly every page. A search for any of several words would have to score almost the whole shard to find ten pages. Older engines threw such words away.

## Options
| Option | Gives | Costs |
|---|---|---|
| Stop words | short lists | phrases made of common words cannot be found; the list differs for each language |
| One limit for each word | skips pages in which only weak words occur | one extreme page spoils the limit of the whole word |
| One limit for each block of 128 pages | skips where nothing good can be | 8 bytes more for each block, a more difficult loop |
| Lists sorted by score | stops early | words cannot be joined by page number; updates are expensive |

## Decision
Limits for each block: the largest frequency and the shortest page length in it. They are stored as these two numbers, not as a finished score, because the average length changes as the index grows. In the last step the words are asked in the order of their importance, and a page is
dropped as soon as the rest cannot save it.

## Consequences
{{PRUNING}}
- The result is exactly that of a search without skipping, including the order of equal scores. 500 random queries check it.
- The number of pages found becomes a lower limit, "at least", for searches with any word.
- The fame of a page belongs into the limit. If it is forgotten, famous pages with weak words disappear silently.
- Largest frequency and shortest length may come from two different pages, so the limit is a little too high. That costs speed, never correctness.

## When to choose differently
When the exact number of results or counts by category are needed: then every page must be visited anyway. When all words are required, the jumps of the rarest word are enough, and that is what the default search does.
