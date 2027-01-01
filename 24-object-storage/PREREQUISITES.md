# Prerequisites

| Needed | For |
|---|---|
| Docker with Compose, 3 GB of free memory in its virtual machine | the stack, and the integration tests (Testcontainers starts PostgreSQL 18.7) |
| JDK 25 | tests, load test, benchmark. The containers bring their own |
| curl 8 or newer | `--aws-sigv4` makes the signatures in the scripts |
| bash, dd, cmp, awk, shasum | `run.sh` and the smoke test; the ones of macOS are fine |

Gradle 9.9.4 comes with the wrapper. The first build downloads libraries and base images; after that no network is needed.

Settings of the gateway without a safe default, all as environment variables: `OBJECTS_NODES` (`id=zone=url`, comma separated), `OBJECTS_NODE_TOKEN`, `OBJECTS_KEYS` (`accessKey:secret:owner[:admin]`), `DB_URL`, `DB_USER`,
`DB_PASSWORD`. The storage node needs `NODE_TOKEN`. All others have defaults in `application.yml` and at the end of `StorageNode.java`.
