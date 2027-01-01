# Decision records

| Record | Decision |
|---|---|
| [0001](0001-replicated-log-not-redis-or-a-row.md) | Keep the locks in a Raft log, not in one Redis or one database row |
| [0002](0002-one-counter-for-all-tokens.md) | One counter for all fencing tokens, shown to the store on the read as well |
| [0003](0003-lease-length.md) | A lease of about ten seconds, chosen by the client between 2 and 60 |
| [0004](0004-renewals-stay-out-of-the-log.md) | Renewals are confirmed by a majority but not written down |
| [0005](0005-reads-prove-leadership.md) | A read asks a majority "am I still the leader?" and writes nothing |
| [0006](0006-five-nodes.md) | Five nodes, an odd number, fixed |
| [0007](0007-one-thread-and-the-plain-jdk.md) | One thread owns the state; plain JDK around it |
| [0008](0008-a-simulator-before-a-cluster.md) | Test the protocol in a simulator that can replay every accident |
| [0009](0009-promise-only-what-is-on-disk.md) | Nothing is promised before the disk has it, and a damaged log stops the node |
