# Prerequisites

| Needed | For | Version used here |
|---|---|---|
| Docker with Compose | The stack and the container tests | Engine with control groups version 2 (`docker info` shows `Cgroup Version: 2`) |
| Java | Gradle builds and the load test | 25 |
| bash, curl, python3 | `run.sh` and the scripts | bash 3.2 of macOS is enough |
| Free memory in Docker | The stack | 1.9 GB |
| Free ports | | 21932, 21980, 21981, 21982 on 127.0.0.1 |

Gradle comes with its wrapper. The images `postgres:18.7-alpine`, `eclipse-temurin:25-jdk` and `25-jre`, and for the noise measurement `busybox:1.37.0`, are pulled when missing. Building the sandbox image installs Python from the package archive of the distribution, so the earliest build needs the internet.

**Linux without Docker Desktop.** The sandbox uses only what the kernel offers to every container: namespaces, control groups, seccomp. If Docker runs without root, limits on memory and processes need control group delegation; the sandbox refuses to start if they are missing.

**No hypervisor or gVisor is needed** for the local stack. They belong to the production overlay, which cannot be tried on Docker Desktop.
