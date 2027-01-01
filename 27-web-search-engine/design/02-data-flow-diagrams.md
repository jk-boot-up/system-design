# Data flow

Two flows meet only in the leaves: pages flow in slowly through a log, and questions flow through quickly without touching the log.

## Pages: from the crawler to a searchable index

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--pages-from-the-crawler-to-a-searchable-index.dark.svg">
  <img alt="Pages: from the crawler to a searchable index diagram" src="diagrams/data-flow-diagrams--pages-from-the-crawler-to-a-searchable-index.light.svg">
</picture>

The page log keeps only the latest state of each page together with the number of its last change. A leaf asks for "everything of my shard after number *n*", so a
copy that was away for a minute and a copy that starts empty run the same code. Nothing is sent to a leaf; it takes what it is ready for.

## Fame: from links to a number per page

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--fame-from-links-to-a-number-per-page.dark.svg">
  <img alt="Fame: from links to a number per page diagram" src="diagrams/data-flow-diagrams--fame-from-links-to-a-number-per-page.light.svg">
</picture>

Ranks live beside the segments, not in them. A new rank for every page changes 4 bytes per page in memory and leaves the index files alone.

## Questions: from the browser to ten results

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--questions-from-the-browser-to-ten-results.dark.svg">
  <img alt="Questions: from the browser to ten results diagram" src="diagrams/data-flow-diagrams--questions-from-the-browser-to-ten-results.light.svg">
</picture>

What crosses the network in the ranking phase is small: at most `(from + size) · 2` entries of five numbers per shard. Titles and texts are fetched only for the
pages that are really shown.

## What is stored where

| Data | Truth | Copies | If a copy is lost |
|---|---|---|---|
| Pages, links, change numbers | PostgreSQL | none here; a standby in production | restore the backup, let the crawler send again |
| Segments, deleted pages | derived | each leaf, on its own disk | the leaf reads the log again from zero |
| Ranks | derived | PostgreSQL, and memory of the leaves | run the job again |
| Cached answers | derived | memory of each root | nothing to do |
