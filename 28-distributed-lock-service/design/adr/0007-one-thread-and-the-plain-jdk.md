# 0007 One thread owns the state; plain JDK around it

## Context

Raft has a dozen variables that must change together. The node also needs an HTTP interface, connections between nodes, files and metrics, in 192 MB of
memory, five times on one computer.

## Options

| Option | Good | Cost |
|---|---|---|
| Locks around shared state, one thread per request | Familiar | Every pair of variables is a possible race, and a disk write inside a lock stops everybody |
| **One thread for the state, a queue in front, virtual threads for connections** | No races by design; whatever has gathered in the queue shares one disk write | One core is the limit for changes |
| A web framework around it | Ready-made validation, metrics and configuration | More than 100 MB of memory per node before the first lock, for eight routes |
| Netty for the HTTP side | Most requests per core | A second programming model; the disk, not HTTP, is the limit for changes |

## Decision

`RaftNode`, `LockTable` and `LockServer` have no threads, files, sockets or clocks. `LockNode` runs them: take up to 1,024 waiting items, run them,
then `flush()` once. HTTP is the JDK's own small server with a virtual thread per request, connections between nodes are plain sockets, and JSON is
the only library.

## Consequences

- Group commit comes for free: a hundred commands that arrive together cost one disk write (`commandsThatArriveTogetherShareOneDiskWrite`). This is why
  7,517 changes a second are possible with 128 clients and only 613 with one.
- The leader sends entries to the followers before it writes them to its own disk, so the two disk writes overlap. It counts itself only afterwards.
- A snapshot is written by the same thread. With 6 MB that is a pause of some tens of milliseconds, far below the election timeout; with hundreds of
  megabytes it would need its own thread.

## When to choose differently

A service with dozens of routes, a relational database and several teams is better off with a framework. If one core is no longer enough, split the
names over several groups before anything else.
