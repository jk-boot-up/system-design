# 07 State diagrams
**Circuit breaker around Redis (Resilience4j; 20-call window, ≥ 10 calls, 50 % failures, 5 s open)**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--state-diagrams.dark.svg">
  <img alt="State diagrams diagram" src="diagrams/state-diagrams--state-diagrams.light.svg">
</picture>
While Open, decisions go straight to the local limiter (fail-open rules) or are refused (fail-closed): no 50 ms waits pile up. `ratelimit_breaker_open` is 1 in Open and HalfOpen.
**A token bucket for one key**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--state-diagrams-2.dark.svg">
  <img alt="State diagrams diagram" src="diagrams/state-diagrams--state-diagrams-2.light.svg">
</picture>
