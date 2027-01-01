# The journal holds commands

## Context

After a crash the exchange must know every open order, every balance and its place in every queue. Something has to be written before a member hears "accepted".
The smaller and simpler that something is, the faster an order can be confirmed.

## Options

| Option | What it costs |
|---|---|
| Save the changed state (rows for orders, accounts, levels) | One large order may change hundreds of rows. Both the old and the new state must survive a crash in the middle, so the store keeps its own log anyway |
| Log the events (accepted, traded, cancelled…) | Several records for each command. Reading them back is easy and independent of the code version. A half-written group of events must be recognised |
| **Log the commands, compute the events again** | One record of 64 bytes for each command, whatever it causes. The program must be deterministic, and a new version of the rules changes the meaning of an old journal |
| Log both, and force both to the disk | Twice the writing for the same safety |

## Decision

The journal holds commands: the input after it got its sequence number and its time. Events are written to a second file that is not forced to the disk, because
it can always be made again from the journal. Recovery loads the newest snapshot, applies the commands after it, and replaces the end of the event file.

Three things that would break determinism are kept out by construction: the time is a field of the command, order ids are sequence numbers, and nothing in the core walks a
hash table. A digest over every event is compared between primary and standby at every 1,024th command, so a mistake is noticed while it is small.

## Consequences

- One command is 64 bytes: 100 million commands of a day are 6.4 GB.
- Record *n* starts at byte 64 × (*n* − 1). There is no index to build or repair.
- Commands that are refused are in the journal too. A refusal depends on the state at that moment, and the repeat of a refused order must be refused again.
- An auditor can replay any moment of any day.
- A change of the matching rules must not happen in the middle of a journal: take a snapshot at the end of the day, start the new version from it, and keep the old
  program with the old journals. The fingerprint of the rules in snapshots and in the greeting between nodes refuses mixtures.

## When to choose differently

Log events when several programs with different release dates read the history, or when the outcome depends on something outside, such as an answer from another
company. Then the answer itself must be stored, because asking again gives another one.
