# Prerequisites

| Needed | For |
|---|---|
| Docker with Compose, 2 GB free in its virtual machine | The local stack: 1,888 MB of memory limits |
| `bash`, `curl`, `python3` | `run.sh` and the smoke test |
| A JDK 25 | `./run.sh test` and `./run.sh load`; the stack itself builds inside Docker |
| Node with Playwright (optional) | `tests/e2e/page.cjs` and rendering the documents with `tools/docs.sh` |

No account, no key and no map data are needed. The first build downloads base images and libraries.

| Setting | Default | Meaning |
|---|---|---|
| `MAPS_ROLE` | `navigation` | `navigation`, `traffic` or `fleet` |
| `MAPS_CITY_SIZE` | 200 | Lines of the street lattice; all roles must use the same |
| `MAPS_OPERATOR_TOKEN` | none | At least 16 characters; without it the traffic role does not start and operator calls are refused |
| `KAFKA`, `DB_URL`, `DB_USER`, `DB_PASSWORD` | local ports | Where the log and the database are |
| `FLEET_VEHICLES` | 250 | Simulated drivers |
