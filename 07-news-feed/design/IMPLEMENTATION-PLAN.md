# Implementation plan
| # | Item | Done when | Status |
|---|---|---|---|
| I1 | Snowflake ids, merge | 160k concurrent ids unique; clock-step test | ✅ |
| I2 | Timeline cache | push only when built; trim; range with cursor | ✅ |
| I3 | Feed service | pagination, celebrity pull, rebuild, follow/unfollow, delete | ✅ |
| I4 | Compose, smoke, k8s, CI | smoke passes | ✅ (CI not run here) |
| I5 | Durable fan-out, ranking | | ⏳ |
