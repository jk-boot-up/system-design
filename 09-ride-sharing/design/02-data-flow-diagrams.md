# 02 Data flow diagrams
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--data-flow-diagrams.dark.svg">
  <img alt="Data flow diagrams diagram" src="diagrams/data-flow-diagrams--data-flow-diagrams.light.svg">
</picture>
| Data | Where | Lifetime |
|---|---|---|
| driver position, availability | Redis `drv:{id}` hash, `cell:{hash}` sets | 2 min after the last update (a silent driver leaves matching after 30 s) |
| trips, offers, tried-driver list, fares | PostgreSQL `trips` | permanent |
| surge | computed per request from demand and supply | not stored |
Truth for "who is on a trip" is PostgreSQL (two partial unique indexes); Redis only answers "who is near".
