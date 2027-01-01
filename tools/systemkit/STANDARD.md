# The standard for a system folder

What every system from 14 onwards holds, and how it is checked: `python3 tools/systemkit/check.py <folder>`. The reader is an engineer who
prepares for a system design interview and then wants to run, break and measure the design on their own computer.

## 1. Rules for everything

- **Original work.** Text, diagrams and code are written for this repository, not copied or paraphrased from books, courses or articles.
- **True.** Every number is either measured here (say how), or arithmetic shown in full. Documents describe the code as it is. A test that did
  not run is never reported as passed; `STATUS.md` says what was run and what was not.
- **Names, not numbers.** Demos, scenarios, animations and examples are called by what they show ("Two buyers, one unit"), never "1st demo",
  "demo 2" or "scenario 3".
- **Self-contained.** A folder never refers to another system's folder. No `TODO`, no stubs that pretend to work.
- **Plain words.** Short sentences; every acronym spelled out where it first appears.

## 2. It runs on 8 GB of memory and 8 cores

- The Docker virtual machine has 4 GB and shares it with other containers: all `mem_limit`s of the default compose stack add up to **at most
  2.2 GB**, less where possible. Java containers: `-XX:MaxRAMPercentage=60`, `-XX:+UseSerialGC`, 256–384 MB each.
- `run.sh` in the system's folder is the one command: `./run.sh up | demo | test | load | down`. `demo` tells the story in the terminal, with a heading for
  what each part shows. It must work with macOS bash 3.2 (no associative arrays, no `timeout`).
- Use the smallest real component that shows the idea. Prefer images already on the computer: `postgres:18.7-alpine`, `redis:8.4.8-alpine`,
  `apache/kafka:4.1.0`, `rabbitmq:4.2-management-alpine`, `eclipse-temurin:25-jre`. Pin every version.
- What cannot run here (several regions, hundreds of nodes, terabytes, special hardware) still gets its code or configuration where that is
  useful, and the README section **"What runs on this computer and what does not"** says so: what, why not (with the number that rules it out), and
  what stands in for it locally.

## 3. Code

- Java 25, package `com.jkbootup.<system>`. Any framework that fits (Spring Boot 4.2, Netty, gRPC, Kafka Streams, Lucene, plain JDK…); choose per
  problem and say why in a decision record. Where the problem *is* the infrastructure, the core is written by hand.
- Each service is its own Gradle build with wrapper 9.9.4 and version catalog; copy the shape of `11-ticket-booking/services/booking-service` (build
  files, Dockerfile, wrapper), nothing else.
- The core algorithm is pure Java without framework types, with comments that explain *why*. Inject the clock and randomness.
- Validation, RFC 9457 problem details, graceful shutdown, health, Prometheus metrics, structured logs where there is an HTTP service. Every retried write is
  idempotent. Compose publishes ports on `127.0.0.1` only.

## 4. Tests (at least 30)

- Unit and property-style tests of the core, including its invariants under concurrency, with fixed seeds.
- Integration tests on real stores with Testcontainers, tagged `@Tag("containers")`, run by `./gradlew test -PwithContainers`.
- Failure tests: the dependency is down, the message comes twice, the process dies between two steps.
- `tests/e2e/smoke.sh` runs a journey on the compose stack.
- `tests/performance/`: a load test that takes about a minute, and `results.md` with the machine, command, throughput and p50/p95/p99 really
  measured, and what limits them. A micro-benchmark is fine for an in-process core.

## 5. Documents (`design/`)

`SPEC`, `README`, `01-high-level-design`, `02-data-flow-diagrams`, `03-deployment`, `04-database-design`, `05-sequence-diagrams`,
`06-flow-diagrams`, `07-state-diagrams`, `08-class-diagrams`, `09-api-catalogue`, `10-event-catalogue`, `11-system-module-service-diagrams`,
`12-security-design`, `13-observability-and-slos`, `14-capacity-and-performance`, `15-runbooks`, `16-interview-guide`. Diagrams are Mermaid blocks; `tools/docs.sh`
turns them into light and dark SVG and renders the HTML pages.

- **14 capacity**: the arithmetic from users to requests, storage, bandwidth and nodes; the measured local numbers; the bottleneck; what changes at 10× and 100×.
- **16 interview guide**: clarifying questions, a 45-minute plan, the estimate, the core trade-off, deep dives with answers, follow-up questions with answers, common mistakes.
- **`adr/`**: at least six decision records, each with `## Context`, `## Options` (a table with what each costs), `## Decision`,
  `## Consequences`, `## When to choose differently`. They answer "why this and not that" with this system's own numbers.

## 6. The animation (`design/walkthrough/walkthrough.json`)

- At least 6 scenarios and 36 steps: the main path, the hard part in slow motion, contention or load, at least two failures and their recovery, growth.
- Read aloud by Amy (the engine does this). Narration is spoken language, at most 60 words a step, with real values that the code produces. Each
  step says *why*, not only what. Spell symbols the way they are said ("two to the power of 32").
- `state` shows the data structure changing (queue, ring, tree, table), with values that follow from the step before. Every scenario has it.
- Nodes are 228×78: centres at least 238 apart sideways or 100 apart vertically; keep the drawing about 1150×640 so text stays readable.
- Amy only, in tests too: play it with `tools/systemkit/heavy.sh browser node tools/systemkit/play.cjs <folder> <folder for pictures> [scenario:step ...]`.
  It fails when Amy does not speak or when another voice is used. Never block `amy.js` in a test: the page then falls back to the voice of the
  computer, and macOS plays that aloud.
- Look at it: the same command takes pictures of steps in light and dark. Fix overlaps and cut-off labels.

## 7. Heavy commands take turns

Every Gradle, Docker, load-test and browser command goes through `tools/systemkit/heavy.sh <kind> <command>`:

| Kind | For | At a time |
|---|---|---|
| `gradle` | compile, unit tests, in-process benchmarks | two |
| `containers` | Testcontainers suites (`-PwithContainers`) | two |
| `docker` | image builds, compose stacks with smoke and load test | alone |
| `browser` | `tools/docs.sh`, screenshots | one |

- Start it in the background and carry on writing while it waits. Places are given in the order of asking; `heavy.sh status` shows the queue.
- Everything ends. A command is stopped after 10 to 25 minutes, but do not count on that: every test that talks to another process has a time limit of its own
  (`@Timeout`, client timeouts), so a hang is a failing test with a name and not a silent queue.
- One `docker` turn does it all: build, start, smoke, load test, save the results, and `docker compose … down -v` in a `trap`, for your project only.
- Waiting costs nothing if you do not look: when only queued work is left, pause until it reports (the Yield tool) instead of asking for the queue again and again.
- Scratch files go into a folder of your own, named like your system. Never stop, remove or prune anything that is not yours.

## 8. Ports, names, workflow

Host ports: `20400 + 100 × (number − 14)` up to `+99`. Compose project name and Kubernetes namespaces: the folder name without its number.
Workflows: `.github/workflows/<folder name without number>-<service>.yml`, in the shape of `tickets-booking-service.yml`.

## 9. Working in stages

- Order: compiles, unit tests, container tests, stack with smoke and load test, documents, animation, checker. After each stage write what was really run
  into `STATUS.md`, so that work can stop at any moment and go on later.
- While fixing, run only what failed (`--tests`), then the whole suite once at the end. Slow suites of different services do not depend on each other: start them
  together and let the queue order them.
- A failing test is a finding. Fix the cause; never delete, weaken or skip a test to get past it.
