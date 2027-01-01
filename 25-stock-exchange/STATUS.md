# Status

Only what was really run is listed as run.

| Part | State |
|---|---|
| matching-engine | 87 tests, none failed: 83 unit and in-process tests, 4 on a real PostgreSQL |
| exchange-gateway | 38 tests, none failed: 31 unit tests, 7 on a real PostgreSQL. Runs again after the history was made faster |
| Compose stack | smoke, load, web page and demo ran once; the smoke test after the load failed because the history was minutes late. The history is faster now and the test waits for it; both run again |
| Documents and animation | rendered; measured numbers are missing |
