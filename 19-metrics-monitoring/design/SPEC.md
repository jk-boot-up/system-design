# Specification: metrics and monitoring

## 1. The problem

A company runs a few hundred services on about 2 000 machines and containers. When something breaks, people want to know within a minute or two *that* it is broken, and then find out *where*. This system collects numbers from every process, keeps them, draws them as graphs, and wakes somebody when a rule says so.

It is built by hand, down to the bits on the disk, because here the infrastructure is the problem: the interesting questions are how a million slowly changing numbers are stored cheaply, how they are found again, and how an alert reaches one person exactly when it should.

## 2. Words used here

- **Metric**: something that is measured, such as `http_requests_total`.
- **Label**: a name and a value that tell measurements of the same metric apart, such as `route="/cart"`.
- **Series**: one metric with one set of labels. `http_requests_total{route="/cart",code="500"}` is a series.
- **Sample**: one value of a series at one time.
- **Counter**: a number that only grows and begins at zero when its process starts. **Gauge**: a number that goes up and down.
- **Histogram**: counters for "how many took at most this long", one for each limit.
- **Target**: a process that exposes its metrics over HTTP. **Scrape**: reading them once.
- **Head**: the newest samples, in memory. **Block**: a folder with the samples of two hours or more, never changed again.
- **Cardinality**: the number of series, and so the number of different label values.

## 3. What it must do

| Nr | Requirement | Where |
|---|---|---|
| F1 | Scrape targets on a schedule; know when one does not answer | `Scraper`, `Target` |
| F2 | Accept pushes from jobs that end too early to be scraped; a repeated push changes nothing | `HttpApi.push`, `Head.append` |
| F3 | Store samples compressed; survive a kill of the process | `XorChunk`, `Wal`, `Head`, `BlockWriter` |
| F4 | Find series by any combination of labels, with regular expressions | `LabelIndex`, `Postings` |
| F5 | Answer queries: rates, sums over labels, quantiles, for one moment or as a graph | `Parser`, `Engine` |
| F6 | Record the results of costly queries under a new name | `RuleEngine` |
| F7 | Alert rules with a waiting time, and an end that does not flutter | `AlertRule` |
| F8 | One message for many alerts; silences; causes that hide their symptoms | `Router` |
| F9 | Keep coarse copies for years and delete by age | `Downsampler`, `Compactor`, `Tsdb.expire` |
| F10 | Show who causes many series, and refuse an explosion | `/api/v1/status/cardinality`, limits |

## 4. How well it must do it

| Quality | Goal | Shown by |
|---|---|---|
| Write rate | 66 667 samples a second for a million series at 15 s | benchmark and load test, document 14 |
| Size | under 3 bytes a sample on disk for typical data | `StoreBench`, `PostgresYardstickIT` |
| Loss | nothing when the process is killed; at most one second after a power cut | smoke test; `WalTest` |
| Freshness | a sample can be queried as soon as its scrape is stored | `ServerTest` |
| Alert delay | waiting time of the rule + one round + time to gather company | smoke test |
| Availability | one of two servers may be down without a gap in alerts | smoke test |
| Right answers | the same numbers as Prometheus for the supported language | `PrometheusYardstickIT` |

## 5. What it does not do

- **Logs and traces.** They have other sizes and other questions. A label with a request number is a log in disguise.
- **Billing.** Between two scrapes a restart can hide a few events. Money needs every event.
- **Discovery of targets** through a cloud or Kubernetes API. Targets come from the configuration file.
- **One view over many servers.** Ten pairs of servers would need a component that asks all of them. The design is described in document 14, not built.
- **User accounts.** One token protects the interface; people and roles belong in front of it.

## 6. The parts

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/spec--the-parts.dark.svg">
  <img alt="The parts diagram" src="diagrams/spec--the-parts.light.svg">
</picture>

| Service | Language and libraries | State |
|---|---|---|
| `metrics-server` | Java 25, JDK HTTP server, Jackson | its own folder: log and blocks |
| `alert-router` | Java 25, JDK HTTP server, Jackson | one JSON file |
| `demo-shop` | Java 25, nothing else | none; it plays the shop, a fleet of machines, and the pager |

## 7. Rules that always hold

These are the invariants; each has a test.

1. The samples of a series have strictly growing times.
2. A sample is in the log before it can be seen.
3. A query sees each accepted sample exactly once, also while blocks are cut and merged.
4. A block is complete or it does not exist.
5. What a chunk returns is bit for bit what was put in, NaN included.
6. The increase of a counter from coarse blocks equals the increase from raw samples.
7. Two servers that report the same alert cause one message.
8. A rule that cannot be evaluated leaves its alerts as they are.

## 8. How it is accepted

All unit and container tests pass, `tests/e2e/smoke.sh` passes on the compose stack, and the numbers of the load test are written down with the machine on which they were measured. `STATUS.md` says which of these were really run.
