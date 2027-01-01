# Status

✅ run, with the result · 🔄 written, not run · ❌ not possible here

| Area | Item | Status |
|---|---|---|
| Tests | click-aggregator, unit: 55 test cases on the core and the replay | ✅ pass |
| Tests | click-aggregator, Kafka and PostgreSQL containers: 10 tests | 🔄 8 passed, 2 failed because of a wrong JDBC call in `ReplayStore.close`; repaired, waiting for the next run |
| Tests | report-api: 11 unit cases and 7 on PostgreSQL | ✅ pass |
| Tests | click-collector | 🔄 one unit test found that a token had several valid spellings; repaired, waiting for the next run |
| Measure | in-process benchmark of the core | ✅ |
| Deploy | compose stack, smoke test, demo, load test | 🔄 |
| Deploy | Kubernetes: both overlays render | ✅ rendered, ❌ not applied |
| Design | documents, eight decision records, animation with 8 scenarios and 54 steps | 🔄 written, not rendered |
