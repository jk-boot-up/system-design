# Decision records

Each record gives the situation, the choices with their price, the decision and the point where another choice would be better.

| Record | In one sentence |
|---|---|
| [One thread owns the books](0001-one-thread-owns-the-books.md) | All matching runs in one thread behind a ring; there is no lock anywhere near an order book |
| [The journal holds commands](0002-the-journal-holds-commands.md) | What was asked is stored, what happened is computed again |
| [Match first, tell later](0003-match-first-tell-later.md) | Results wait behind a commit number, so matching never waits for the disk |
| [Flat arrays, no garbage](0004-flat-arrays-no-garbage.md) | Orders are slots in arrays that are made once at the start |
| [A witness instead of a lease](0005-a-witness-instead-of-a-lease.md) | One row decides between two nodes, and safety needs no clock |
| [Feeds are positions in a file](0006-feeds-are-positions-in-a-file.md) | Every reader of events has a number, not a queue |
| [One door and one turn each](0007-one-door-and-one-turn-each.md) | What "first come, first served" means in this code, and where it ends |
| [Ordinary sockets](0008-ordinary-sockets.md) | Why the operating system's network stack is used, and what going around it would change |
