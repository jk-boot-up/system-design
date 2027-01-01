# Collaborative editor

Several people type into the same text at the same time. Everybody sees their own letters at once and the letters of the others a moment later. Who loses the connection goes on typing. In the end all have the same text, and no letter is lost.

The merge is written by hand: a sequence CRDT (conflict-free replicated data type) with a tree of letters, in Java for the server and in JavaScript for the browser. Around it: a WebSocket server of which any number can run side by side, an ordered log in PostgreSQL with snapshots, cursors of the others, undo of one's own edits, and a small editor in the browser.

Java 25 · Spring Boot 4.2 · PostgreSQL 18 · Redis 8 · plain JavaScript without a build step

## Run it

```text
./run.sh up      build and start: PostgreSQL, Redis, two editor servers (about 1 GB of memory)
./run.sh demo    tells the story in the terminal: merging, a tunnel, a lost receipt, Redis stopped, a server killed
./run.sh test    unit tests, tests on real PostgreSQL and Redis, tests of the JavaScript half
./run.sh load    40 texts, 200 writers, about a minute
./run.sh down    stops everything and deletes the data
```

What you need is in [PREREQUISITES](PREREQUISITES.md). What was really run, and with what result, is in [STATUS](STATUS.md).

**Try it by hand.** Open <http://localhost:21310/>, choose a name, make a sheet, and share it with "Ben". Open the same address with `&user=Ben` added in a second window, on port 21311 for the other server. Then press "Pull the cable" in one window, type in both, and plug it in again. The panel on the right shows how the text is stored: runs of letters, who typed them, and the places of deleted ones.

## Read it

| If you want | Read |
|---|---|
| The idea with pictures and a voice | [The animation](design/walkthrough/index.html) |
| To prepare for an interview | [Interview guide](design/16-interview-guide.md) |
| The whole design | [Specification](design/SPEC.md), then the [documents](design/README.md) |
| Why this and not that | [Decision records](design/adr/README.md) |
| The algorithm | `services/editor-service/src/main/java/com/jkbootup/editor/core/SequenceDoc.java` |
| Numbers | [Capacity](design/14-capacity-and-performance.md) and [load test](tests/performance/results.md) |

## What is where

```text
services/editor-service    core (the merge, no framework) · session (one thread a document) · store · bus · api · static (the page)
deploy/compose             the local stack            deploy/k8s     base, dev, prod
tests/browser              the JavaScript half, on sessions recorded by the Java half
tests/e2e                  the story as a check; two people in Chromium
tests/performance          load test and results
design                     documents, diagrams, animation
```

## What runs on this computer and what does not

| | Here | Why not, and what stands in for it |
|---|---|---|
| The merge, the server, the page, all failures in the demo | yes | |
| Two servers sharing documents | yes | |
| 50,000 connections | no | At about 150 KB for each connection with its buffers that is 7.5 GB for connections alone, more than Docker has here. The load test uses 200 writers at typing speed; the arithmetic for the rest is in the capacity document |
| Several regions | no | One computer has no distance. The guide discusses a home region for each document |
| A database that fails over to a standby | no | A second PostgreSQL would not show more than the test that pauses the only one: clients keep their edits and send them again |
| Kubernetes | files only | The overlays are rendered by a check, not applied. A cluster beside the stack does not fit into 4 GB |
