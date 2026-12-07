# 15 Runbooks
**Breaker open / fallback in use**
1. Check Redis: reachable from the pods? `INFO`, CPU, memory, eviction, slow log (a Lua script is O(1); a slow log entry means the node is overloaded).
2. If a shard failed over, counters reset: limits are briefly lenient; this is accepted. Nothing to repair.
3. Fallback limits are `limit ÷ FALLBACK_INSTANCES` per pod: make sure the variable matches the pod count (HPA changes it); a wrong value over-limits or under-limits during the outage.
**Everyone is being denied (429 storm)**: look at `ratelimit_decisions_total` by rule; if one rule, check the last configuration change (limit/period typo; a window of `1s` vs `1m`); roll back the configuration; a configuration that fails validation never starts (the rolling update stalls and the old pods keep serving), but a valid-yet-wrong rule is applied to everyone.
**Login refusals (503)**: `login` is fail-closed by design. Restore Redis; if the outage will be long, temporarily switch the rule to OPEN (its local limit still blocks brute force at limit ÷ instances) and redeploy.
**A key is hot (one shard overloaded)**: denials are cheap but still reach Redis; add a gateway-side pre-filter for that key or block it upstream.
**Rule change**: edit configuration → deploy; validation rejects bad rules at start-up (the new pods fail to start, the rolling update stalls, old pods keep serving).
