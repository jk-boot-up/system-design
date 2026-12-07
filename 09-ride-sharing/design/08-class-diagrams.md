# 08 Class diagrams
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--class-diagrams.dark.svg">
  <img alt="Class diagrams diagram" src="diagrams/class-diagrams--class-diagrams.light.svg">
</picture>
`Geohash`, `GeoMath`, `Pricing` are pure and tested against brute force (3 000 drivers × 60 queries, at 60° N and across the date line). `DispatchService` + real PostgreSQL and Redis are covered by the integration tests including concurrent requests for one driver.
