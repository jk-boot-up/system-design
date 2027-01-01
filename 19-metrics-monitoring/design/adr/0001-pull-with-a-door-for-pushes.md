# 0001 Pull metrics, and keep a small door for pushes

## Context

About 2 000 targets expose 500 series each. Somebody has to move those numbers into the store every 15 seconds. Either the server asks each target (pull) or each target sends to the server (push). The choice also decides who knows which targets exist, and what silence means.

## Options

| Option | What it gives | What it costs |
|---|---|---|
| Pull over HTTP | `up == 0` without extra work; the server sets the pace; a person can open `/metrics` in a browser; two servers scrape the same target without the target knowing | the server needs the list of targets and a network path to each; a job that lives for ten seconds is never seen |
| Push from each target | works through firewalls and for short jobs | a silent target may be dead, retired or misconfigured, and the store cannot tell; 2 000 clients can overload a server that comes back; each client must know every server |
| Push to a queue, consumers write | absorbs bursts, any number of readers | a queue to run and to watch, by the system that watches queues; seconds of delay |
| Agent on each machine that pulls locally and pushes in bulk | fewer connections; buffers while the store is away | one more program on each machine, with its own version and its own failures |

## Decision

Pull (`Scraper`), with `POST /api/v1/push` for jobs that end before a scrape can find them.

- One virtual thread per target. A target that hangs costs one sleeping thread until its deadline, and delays nobody.
- Each target has its own place in the interval, derived from its address. 2 000 targets in 15 s are 133 scrapes a second, not 2 000 in the same moment.
- A failed scrape writes `up 0` and ends all series of the target with a stale marker, so a graph stops where the knowledge stops.
- A push must bring a time (`?time=` or one per line). The same body sent twice is then recognised as a duplicate, and the sender may retry after a timeout.

## Consequences

- The list of targets lives in the configuration. Discovery through the Kubernetes API is not built; it would call `Scraper.apply` with a new list, which already keeps unchanged targets running.
- Pushed series have no `up`. A job that should push every night needs an alert with `absent()`.
- The scraper must be able to reach every target. The network policy therefore lets it out to the whole cluster.

## When to choose differently

Push when targets sit in networks that nobody can enter (phones, shops, customers' sites), or when most of the work runs in functions that live for seconds. Take the agent when a region must survive a long loss of its line to the store.
