# 02 Data flow diagrams
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--data-flow-diagrams.dark.svg">
  <img alt="Data flow diagrams diagram" src="diagrams/data-flow-diagrams--data-flow-diagrams.light.svg">
</picture>
| Data | Where | Written by | Lifetime |
|---|---|---|---|
| Token bucket state `{s, ts}` or sliding-window counts `{w, c, p}` | Redis hash per (rule, key) | the Lua script only | TTL = time to full refill (bucket) or two windows (sliding) |
| Rules (id, algorithm, limit, period, burst, failure policy) | configuration, held in memory | operators (deploy-time; a database table is planned) | process life |
| Local fallback counters | process memory | ResilientLimiter on store failure | until the store returns |
Nothing about callers is stored besides the key the caller chose; the service never sees request bodies.
