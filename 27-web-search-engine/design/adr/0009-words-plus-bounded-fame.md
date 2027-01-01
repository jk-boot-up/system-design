# 0009 The score is words plus a bounded amount of fame

## Context
Words alone are easily fooled: in the generated web, as in the real one, some pages repeat their keywords forty times. Links alone know nothing of the question.

## Options
| Option | Gives | Costs |
|---|---|---|
| BM25 only | simple, exact limits | whoever writes the densest page wins |
| Sort by fame among the pages that match | quick to compute | the most famous page wins for every word it happens to contain |
| Product of both | fame counts for more in good pages | a page without links gets nothing; limits become loose |
| Sum with an upper bound | both have a say, limits stay exact | the weight must be chosen |
| A learned model | the best order | clicks, features, training; it is the second stage of large engines |

## Decision
`score = BM25 + 1.5 · r ÷ (r + 3)`, where *r* is PageRank times the number of pages, so 1 is average. An average page gets 0.38 points, one with five times the average 0.94, the most famous almost 1.5. One fairly rare word brings about 3.

## Consequences
- Fame decides between pages that fit equally well, and a word that is missing cannot be replaced by it.
- The bound keeps pruning exact ([0005](0005-block-max-pruning.md)): no page can gain more than 1.5.
- A new page has no rank and starts with its words only. It can be found at once but rises only after the next rank job.
- The ranks live outside the segments, so a nightly job changes four bytes for each page and no index file.
- It does not defeat every trick. For "the violin rosin" a page that repeats exactly these words still comes first in the generated web: 6.15 points for words and 0.46 for links, against 5.02 and 1.43 for the museum's home page. Against this, engines use signs of spam, which are not built here.
- Both parts are in every answer as `textScore` and `linkScore`, so nobody has to guess why a page is at the top.
- The weight 1.5 and the 3 were chosen by looking at results of the generated web. Real pages need judged queries.

## When to choose differently
As soon as there are clicks or judgements: keep this sum as the first stage that picks some hundred candidates, and let a model order them. For a collection without links, use another sign of quality, such as age or number of readers.
