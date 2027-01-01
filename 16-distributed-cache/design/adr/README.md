# Decision records
Each record says what the question was, what each answer would cost, what was chosen, and when another choice would be right.

| Record | In one sentence |
|---|---|
| [0001 A new entry must earn its place](0001-tiny-lfu-admission.md) | Eviction with an admission filter instead of plain least recently used |
| [0002 A hash ring with virtual nodes](0002-hash-ring-with-virtual-nodes.md) | A ring instead of fixed slots, because the ring needs no table to agree on |
| [0003 The client finds the node](0003-client-side-routing.md) | One network trip and no proxy; the price is a library in every application |
| [0004 Wait for deletes, not for sets](0004-asynchronous-sets-confirmed-deletes.md) | The copy may miss a set, never a delete |
| [0005 Voters decide who is in](0005-majority-votes-on-the-map.md) | A majority of three small votes instead of a coordinator or pure gossip |
| [0006 Delete after commit, and once more](0006-cache-aside-with-two-deletes.md) | Cache-aside with an outbox instead of write-through |
| [0007 One right to load](0007-leases-against-stampedes.md) | A lease from the node stops stampedes and the stale-set race with one mechanism |
| [0008 Memory only](0008-no-persistence.md) | A node that restarts is filled by the others, not from a disk |
| [0009 Redis protocol on plain JDK](0009-resp-on-virtual-threads.md) | A protocol that other tools speak, and one virtual thread per connection |
| [0010 Hot keys live in the application](0010-near-cache-for-hot-keys.md) | More nodes do not help one key; a one-second copy in every process does |
