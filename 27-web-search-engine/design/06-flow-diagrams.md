# Decisions inside the code

## Any-word search: which page may be skipped

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--any-word-search-which-page-may-be-skipped.dark.svg">
  <img alt="Any-word search: which page may be skipped diagram" src="diagrams/flow-diagrams--any-word-search-which-page-may-be-skipped.light.svg">
</picture>

The bar is the score of the worst page among the best *k* so far. A page is skipped only when a limit that is certainly too high does not reach it, so the answer is the same as without
skipping. The test `skippingBlocksNeverChangesTheAnswer` compares 500 random queries, including the order of equal scores.

## What the root does with the first answer

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--what-the-root-does-with-the-first-answer.dark.svg">
  <img alt="What the root does with the first answer diagram" src="diagrams/flow-diagrams--what-the-root-does-with-the-first-answer.light.svg">
</picture>

Guessing starts only after every shard has answered. Otherwise the root would "correct" a word that is spelled well and stands on the shard that is silent.

## Which copy gets the call

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--which-copy-gets-the-call.dark.svg">
  <img alt="Which copy gets the call diagram" src="diagrams/flow-diagrams--which-copy-gets-the-call.light.svg">
</picture>
