# Event catalogue

This system publishes no events and reads none. That is a decision, not a gap.

An event "identifier 132271570944000013 was given out" would be useful to nobody: an identifier means something only when another service has stored an object under it,
and that service publishes the event. Several million events a second would also cost far more than the identifiers.

## What an operator may treat as an event
| Occurrence | Where it appears |
|---|---|
| A node took, lost or could not get a worker number | Log line of `LeaseRunner`, counter `ids_lease_steps_total{outcome=…}` |
| The database did not answer a renewal | The same, with `outcome="store_unreachable"` |
| A node refused | Counter `ids_refused_total{reason=…}` |

## Identifiers inside events of other systems
- Use the identifier of the *event* to recognise repeated delivery. It must be fixed when the event is first written, not when it is sent.
- Order by identifier is good enough to sort a page for people. It is **not** good enough to decide which of two changes from different nodes came later: their clocks may
  differ by more than the time between the changes. For that, use a version number of the object itself.
- A reader that asks "give me everything above the last identifier I saw" will miss rows: a transaction that got its identifier early can commit late. Leave a safety
  distance of a few seconds, or use the log of the database.
