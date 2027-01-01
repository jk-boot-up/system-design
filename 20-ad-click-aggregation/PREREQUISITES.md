# Prerequisites

| Tool | Version | For |
|---|---|---|
| Docker with Compose | a virtual machine with 4 GB of memory is enough | the stack and the container tests |
| JDK (Java Development Kit) | 25 | tests, and the load test, which is one Java file without libraries |
| bash, curl, jq, awk | any; the bash 3.2 of macOS works | `run.sh` and the smoke test |

Gradle is not needed; the wrapper in each service brings version 9.9.4. The images `apache/kafka:4.1.0`, `postgres:18.7-alpine`, `eclipse-temurin:25-jdk` and `eclipse-temurin:25-jre` are downloaded at the first start.

Free ports on 127.0.0.1: 21032, 21080, 21081, 21082, 21083, 21092.

Services started by hand need `TOKEN_SECRETS` and `PRIVACY_SECRET` (collector, 32 characters or more) and `REPORT_KEYS` (report API). The compose file has local values for all of them.
