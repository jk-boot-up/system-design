# Prerequisites
| Tool | Version | For |
|---|---|---|
| Docker with Compose | 27 or newer, 4 GB for its virtual machine | `./run.sh up`, `demo`, `load`, `yardstick` |
| JDK | 25 | `./run.sh test` and `bench`; the images bring their own |
| curl | 7.68 or newer (parallel requests) | The demo and the smoke test |
| kubectl | any recent | Only to render the Kubernetes files |
| Node.js and Python 3 | 22 and 3.10 | Only to render the documents (`tools/docs.sh`) |

Gradle comes with the wrapper (9.9.4). The default stack uses 1.6 GB of memory, with the fourth node and the load generator 2.1 GB. Ports 20600–20699 must be free.

**Settings without a default** outside of compose: `NODE_ID`, `CLUSTER_VOTERS` and `CACHE_PASSWORD` for a node; `CACHE_PASSWORD`, `CATALOG_ADMIN_KEY` and `DB_PASSWORD` for the catalogue. Both passwords for the cache and the admin key need at least 16 characters.
