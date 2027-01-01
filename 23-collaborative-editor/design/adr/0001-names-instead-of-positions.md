# 0001. Edits name letters instead of carrying positions

## Context

Two people edit versions of a text that differ. An edit "insert s at 3" is wrong for the other one as soon as anything before position 3 has changed. Edits must work offline for any length of time, may be sent twice, and may be accepted by any server.

## Options

| Option | For | What it costs |
|---|---|---|
| Lock a paragraph | Easy, nothing to merge | Two people cannot write in one paragraph; locks of people who went for lunch |
| Compare and merge whole texts, as version control does | No protocol for single edits | Conflicts that somebody must settle; not for every key press |
| Operational transformation: positions, shifted on arrival | Small messages, no names, no tombstones | A rule for every pair of kinds of edits; a client that comes back is transformed against everything it missed; needs one server that has the order for each document |
| Names for letters (CRDT) | Any order, any server, repetition is harmless, offline for any time | Memory for names and tombstones; harder to explain |

## Decision

Names. A letter is called by the site that typed it and a counter. Inserts and deletes refer to such names only.

## Consequences

- An edit becomes a fact that is true for ever. Sending again, sending to another server and applying late all work without special cases. The tests for a dead server, a lost receipt and a day offline are the same code path.
- The overhead is bounded by storing runs. In a writing simulation with 100,000 key presses, of which one in seven is a correction, the document has 27,799 runs for 72,216 visible letters, and its snapshot is 3.8 times the size of the plain text. Text that is written or pasted without corrections is a single run.
- The algorithm exists twice, in Java and JavaScript. Recorded sessions keep them equal; every change must be made in both.
- The server could be made blind to the text later, because it does not decide who wins.

## When to choose differently

If everybody is always online, sessions are short, and one server per document exists anyway, transformation needs less memory and its messages are smaller. For rich text with tables, a proven library decides the matter more than the theory does.
