# 0007 A sandbox lives long and is cleaned between programs

## Context

A fresh container for each submission is the cleanest start. It also costs a start for each one, and somebody has to have the right to start containers. Here a sandbox stays and runs one program after another.

## Options

| Option | For | Against |
|---|---|---|
| A new container for each test | Nothing can be left behind | The runtime builds namespaces, control groups and mounts each time; needs the right to start containers |
| A new container for each submission | Nothing passes between people | The same, less often |
| **One container, cleaned and checked** | No start, no right to start anything | The cleaning must be complete, and must be proved |
| A pool of warm containers, each used once | Fast and clean | The same right is needed, and a manager for the pool |

## Decision

One container, one program at a time. What could be left behind is made small enough to check:

- **Processes**: everything of the submission's user is killed in one step and then counted.
- **Files**: a submission can write nowhere. Only the compiler gets a folder, and it is emptied afterwards.
- **Shared memory and queues**: not mounted, and refused by the filter.

If the count is not zero, or the folder cannot be emptied, the supervisor ends and the container starts again. The rule is: clean, or gone.

## Consequences

- A program starts after a process start, not after a container start.
- The property "the next program finds an empty cage" is tested after every hostile sample.
- Things that no cleaning reaches stay shared: the page cache and the caches of the processor. A program could tell that somebody else has recently read a file. In this container that says nothing worth knowing.
- A fault in the kernel that changes the running container would reach later programs as well. In production, restarting each sandbox after some hundreds of programs limits that.

## When to choose differently

With microVMs that start from a snapshot, take a fresh one for each submission: the start costs little there, and cleaning becomes a non-question. If submissions may install packages or write files, a container that is used once is the only honest choice.
