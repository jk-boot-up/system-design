# 08 Class diagrams
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--class-diagrams.dark.svg">
  <img alt="Class diagrams diagram" src="diagrams/class-diagrams--class-diagrams.light.svg">
</picture>
`Fanout` is the seam that lets the unit tests run without Redis; the 9 integration tests use two real nodes sharing PostgreSQL and Redis.
