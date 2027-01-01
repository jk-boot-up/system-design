# Prerequisites

| Tool | Version | Needed for |
|---|---|---|
| Docker with Compose | Engine 24 or newer, 2 GB of memory free in its virtual machine | the stack, container tests |
| bash, curl, python3 | any current version; bash 3.2 of macOS is enough | `run.sh`, smoke test, demo |
| JDK | 25 | `./run.sh test` and `./run.sh bench`. Gradle fetches itself |
| Node.js | 22 or newer, with Playwright for the check of the animation | only to render the documents (`tools/docs.sh`) |
| kubectl | 1.30 or newer | only to render the Kubernetes manifests |

Free ports on 127.0.0.1: 21501, 21511, 21512, 21521, 21522, 21532, and 21590 for Prometheus.

The default stack is limited to 1,216 MB; the load generator takes up to 320 MB more while it runs. The images together need about 1 GB of disk. The first build downloads the
JDK image and the Java libraries.
