# 0001 A hardened container is the cage, with gVisor in production

## Context

Programs from strangers must run at a cost of a fraction of a second each. The question is which border lies between such a program and the machine. The stronger the border, the more it costs to start and the more it asks of the machine. The local stack must also work on Docker Desktop with 4 GB of memory and
no nested virtualisation.

## Options

| Option | Border | What it costs | What one kernel fault means |
|---|---|---|---|
| A process with limits | Another user | Nothing | Full access, and the network is open from the start |
| **Container with every lock** | Namespaces, filter, no rights, read-only | Nothing for each run; work to get the locks right | The machine |
| gVisor | A second kernel, written in Go, in user space | System calls several times slower, some memory for each pod, its own runtime on the nodes | A fault in gVisor **and** in the kernel is needed |
| MicroVM (Firecracker, Kata) | Hardware virtualisation | A guest kernel and memory for each machine, bare metal or nested virtualisation | A fault in the hypervisor is needed |
| WebAssembly | The runtime | Java and Python do not simply run there; times differ from a real machine | A fault in the runtime |

## Decision

A container with nine walls, and a supervisor that checks them at the start. The production overlay runs the same image on gVisor, on nodes that hold nothing else.

The programs of a judge calculate, and make few system calls. So the price of gVisor falls on starting and on reading input, while the calculation runs at full speed. That makes gVisor a better fit here than for a database.

## Consequences

- Locally, the kernel of Docker's virtual machine is the last wall. That is honest for a learning project and not enough for strangers.
- The system call filter is an allow list. A new version of Java can need a call that is missing. This has already happened once: `accept` was missing, the supervisor could not be reached, and a test run hung for hours. The list now has a test, and a supervisor that cannot be reached ends itself.
- Times on gVisor differ from times in a plain container. Limits must be measured on the runtime that is used in production.
- The overlay has never run on a cluster here; `STATUS.md` says so.

## When to choose differently

Choose microVMs if the programs need more of the system, such as their own packages, a shell or a network, or if customers pay for separation that an auditor accepts. Choose a plain container only for programs of your own colleagues. If you judge only small functions in one language, ask whether a pure interpreter without any input or output would do.
