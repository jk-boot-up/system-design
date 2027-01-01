# 02 Data flow

## Context: what crosses the border
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--context-what-crosses-the-border.dark.svg">
  <img alt="Context: what crosses the border diagram" src="diagrams/data-flow-diagrams--context-what-crosses-the-border.light.svg">
</picture>

## Inside: which data goes where
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--inside-which-data-goes-where.dark.svg">
  <img alt="Inside: which data goes where diagram" src="diagrams/data-flow-diagrams--inside-which-data-goes-where.light.svg">
</picture>

## What is in a stored value
| Bytes | Content | Used for |
|---|---|---|
| 1 | Format: 1 = present, 2 = known to be absent | An unknown format is treated as a miss and replaced |
| 4 | Milliseconds that the load took | Early refresh: slow loads start earlier |
| rest | The finished JSON | Passed on without being parsed |

Personal data does not flow through this cache. If it did, the time to live would also be the time in which a deleted person is still in memory, and document 12 would have to say so.
