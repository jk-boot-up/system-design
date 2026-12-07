# 08 Class diagrams
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--class-diagrams.dark.svg">
  <img alt="Class diagrams diagram" src="diagrams/class-diagrams--class-diagrams.light.svg">
</picture>
`Merge` and `SnowflakeId` are pure functions/state with unit tests (5); everything that touches PostgreSQL or Redis is tested together (10 integration tests: pagination, push only to built timelines, celebrity pull, interleaving, Redis loss, follow/unfollow, delete, cap, access control).
