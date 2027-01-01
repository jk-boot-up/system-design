# Prerequisites

| Need | Version | For |
|---|---|---|
| Docker with Compose | 27 or newer, 2 GB of free memory | `./run.sh up`, container tests |
| JDK | 25 (Gradle can fetch it) | tests outside of containers |
| bash, curl, python3 | what macOS or Linux brings | `run.sh`, smoke test |

Gradle comes with each service (`./gradlew`, version 9.9.4). Nothing else has to be installed.

Ports 20900 to 20903 on 127.0.0.1 must be free.

Images: `eclipse-temurin:25-jdk` and `25-jre` to build and run; `postgres:18.7-alpine` and `prom/prometheus:v3.15.1` only for the two container tests that compare us with them.

## Single steps

```
cd services/metrics-server
./gradlew test                                          # unit tests
./gradlew test -PwithContainers --tests '*IT'           # against PostgreSQL and Prometheus
./gradlew test -PwithBench --tests '*StoreBench'        # benchmark
```

## Settings

| Variable | Service | Default | Meaning |
|---|---|---|---|
| `CONFIG` | both servers | `/etc/metrics/config.yaml`, `/etc/router/config.json` | configuration file |
| `DATA_DIR` | both | `/data` | log and blocks; state of the router |
| `PORT` | all | 8080 | |
| `REPLICA` | metrics-server | none | name of this copy; goes into the label `replica` of alerts |
| `API_TOKEN` | metrics-server | none: open | token for `/api/` |
| `FLEET_SERIES` | demo-shop | 500 | series of each made-up machine |
