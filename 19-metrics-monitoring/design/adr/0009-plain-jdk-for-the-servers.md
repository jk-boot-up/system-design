# 0009 The JDK's own HTTP server and virtual threads, no framework

## Context

The metrics server is a store with a small HTTP interface: 14 routes, no sessions, no database, no templates. Its heap should belong to series. The whole stack has to fit beside other things into 4 GB.

## Options

| Option | What it gives | What it costs |
|---|---|---|
| Spring Boot | validation, configuration, metrics, health, all well known | a few hundred classes at work and tens of megabytes of heap that hold no series; its metrics library would be watched by a store that reads that same format |
| Netty | the highest number of requests a second | callbacks around code that waits for locks and files; we have hundreds of requests a second, not hundreds of thousands |
| `com.sun.net.httpserver` with virtual threads | plain blocking code, one thread a request, part of the JDK | no routing, validation or problem details: about 100 lines of our own in `HttpApi` |

## Decision

The JDK server, `java.net.http.HttpClient` for scraping, and Jackson for JSON and YAML as the only libraries. The core (`chunk`, `index`, `wal`, `storage`, `query`) uses nothing but the JDK.

## Consequences

- What a framework would give is written by hand and tested: limits on bodies, 405 with `Allow`, problem details (RFC 9457), an orderly stop, health.
- In the running stack a metrics server with 24 targets and about 10 300 series used 132 to 173 MB of memory in all.
- The JDK server speaks HTTP/1.1 without encryption. TLS ends in front of it (see 12-security-design).

## When to choose differently

As soon as there are users with roles, forms, or a relational database, take the framework. Take Netty or a similar library when a single node must accept pushes from tens of thousands of open connections.
