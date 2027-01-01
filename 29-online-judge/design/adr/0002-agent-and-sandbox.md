# 0002 Two containers for a runner: one with the network, one with the program

## Context

A runner must do two things that do not belong together. It has to fetch tasks and report results, which needs the network and a secret. And it runs hostile programs, which must have neither.

## Options

| Option | For | Against |
|---|---|---|
| One container does both, the program runs as another user | Simple | The container has a network and a secret; one fault in the filter opens both |
| The agent starts a new container for each program through the Docker socket | Clean start every time | The socket is full power over the host, held by the part closest to the hostile code |
| **Agent and sandbox, joined by a socket file** | The sandbox can have no network at all, and nothing worth stealing | Two containers, and a small protocol between them |
| The sandbox fetches files from a shared folder | No protocol | Both sides must poll; half-written files; a folder that both can write |

## Decision

Two containers and a Unix domain socket on a small shared volume. A socket file works without any network, and the kernel checks its file mode: root and the agent's group may use it, the submission's user may not. The protocol has four operations with lengths in front of every field.

The comparison with the expected answer happens in the agent. So the most valuable data of a contest, its answers, are never in the same container as a hostile program.

## Consequences

- Output of up to a megabyte crosses the socket for each test. That is a copy in memory and does not show in the measurements.
- A frame from the sandbox is treated as hostile: lengths are checked before memory is reserved, names must be plain file names.
- Each side can die alone. Every call of the agent therefore has a deadline, and it claims nothing while its sandbox does not answer.
- In Kubernetes the two share one network, because they are in one pod. There the filter and the network policy have to hold, as described in [deployment](../03-deployment.md).

## When to choose differently

If each program gets its own microVM, the border lies there, and the agent can live on the host and talk over a virtual socket. If the programs need a network, for example to test a web server, give the sandbox a private network with no way out.
