# 07 State diagrams
**Link lifecycle**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--state-diagrams.dark.svg">
  <img alt="State diagrams diagram" src="diagrams/state-diagrams--state-diagrams.light.svg">
</picture>
**Cache entry for a key (redirect-service)**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--state-diagrams-2.dark.svg">
  <img alt="State diagrams diagram" src="diagrams/state-diagrams--state-diagrams-2.light.svg">
</picture>
**Redis errors**: a failed read or write is counted (`redirect.resolve{source=redis_error}`) and the request is answered from the database; the L1 cache and the replica carry the load until Redis returns. There is no circuit breaker in this version (the 100 ms client timeout bounds the cost of each failure).
