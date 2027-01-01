# Decision records

Why this and not that, with the numbers of this system.

| Record | Decision |
|---|---|
| [0001](0001-container-as-the-cage.md) | A hardened container is the cage, with gVisor in production |
| [0002](0002-agent-and-sandbox.md) | Two containers for a runner: one with the network, one with the program |
| [0003](0003-queue-in-postgresql.md) | The queue is a table, and its waiting time decides the number of runners |
| [0004](0004-fair-queueing.md) | Fair order by virtual start time |
| [0005](0005-processor-time.md) | Processor time decides, and a near miss is run again |
| [0006](0006-fan-out-tests.md) | Tests are shared out in tasks of five |
| [0007](0007-one-sandbox-many-programs.md) | A sandbox lives long and is cleaned between programs |
| [0008](0008-structure-fingerprints.md) | Copies are found by the structure of the program |
