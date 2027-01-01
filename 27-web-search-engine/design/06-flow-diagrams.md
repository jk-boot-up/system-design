# Decisions inside the code

## Any-word search: which page may be skipped

```mermaid
flowchart TB
  s[sort the words by their current page] --> p{limits added up from the left<br>+ best fame ≥ bar?}
  p -->|never, for all words| stop[segment finished]
  p -->|first at word p| b{limits of the blocks that hold<br>this page + best fame ≥ bar?}
  b -->|no| skip[jump behind the nearest block end] --> s
  b -->|yes| f{block limits + fame of<br>this page ≥ bar?}
  f -->|no| one[go to the next page] --> s
  f -->|yes| l{do all words left of p<br>stand on this page?}
  l -->|no| adv[advance them to it] --> s
  l -->|yes| score[compute the score, raise the bar] --> s
```

The bar is the score of the worst page among the best *k* so far. A page is skipped only when a limit that is certainly too high does not reach it, so the answer is the same as without
skipping. The test `skippingBlocksNeverChangesTheAnswer` compares 500 random queries, including the order of equal scores.

## What the root does with the first answer

```mermaid
flowchart TB
  r[answers of all shards, or the deadline] --> none{any shard answered?}
  none -->|no| e503[503, try again in a second]
  none -->|yes| all{all of them, completely?}
  all -->|no| partial[show it, partial = true, do not cache]
  all -->|yes| rare{fewer than 3 pages found, or<br>a word that fewer than 3 pages use?}
  rare -->|no| show[fetch snippets, cache]
  rare -->|yes| close{a close word in at least<br>3 and 100 times as many pages?}
  close -->|yes, and nothing was found| corrected[search again with it,<br>say so]
  close -->|yes, but something was found| mean[only offer it] --> show
  close -->|no| relax{nothing found, several words?}
  relax -->|yes| any[search again with any of the words,<br>say so]
  relax -->|no| show
```

Guessing starts only after every shard has answered. Otherwise the root would "correct" a word that is spelled well and stands on the shard that is silent.

## Which copy gets the call

```mermaid
flowchart LR
  c[copies not tried yet] --> t{paused after 3 failures,<br>and the 2 s are over?}
  t -->|yes| trial[this one, as a trial]
  t -->|no| o[leave paused copies out] --> m[smallest average time × open calls]
  m --> n{none left?}
  n -->|yes| last[take a paused one anyway]
```
