# 0003 A lease of about ten seconds, chosen by the client between 2 and 60

## Context

A holder that crashes cannot release its lock. So a lock belongs to a session, and a session ends when it is not renewed. The length of the lease is
the time others wait after a crash; it is also the time a healthy client may be silent before it loses everything.

## Options

With a renewal after each third of the lease, and 50,000 sessions:

| Lease | Others wait after a crash, at most | Silence that costs a healthy client its locks | Renewals per second |
|---|---|---|---|
| 2 s | 2 s | 2 s: one long garbage collection, or one change of leader | 50,000 / 0.67 = 75,000 |
| **10 s** | 10 s | 10 s: longer than a change of leader (1.0 to 2.8 s here) | 50,000 / 3.33 = 15,000 |
| 60 s | 60 s | 60 s | 50,000 / 20 = 2,500 |
| none, a person releases it | until somebody is woken up | never | 0 |

## Decision

The client names its lease when it opens the session; 10 seconds is the advice, 2 to 60 the limits. The client counts from the moment before it
*sent* the renewal, the leader from the moment the renewal *arrived*. The client therefore always stops first, as long as the two clocks run at nearly
the same speed. No time of day is compared anywhere, only differences on one machine's steady clock.

## Consequences

- A lease must outlast a change of leader. A new leader gives every session a full lease from the moment it takes over, so an election never ends a
  session. The price: after a crash of client *and* leader, others wait up to an election longer.
- A clean shutdown closes the session, and the next client does not wait at all.
- The session, not the lock, is renewed. A client with 100 locks sends one renewal, not 100.

## When to choose differently

For leader election inside a system that must react quickly, take 2 to 5 seconds and accept that a pause costs the leadership. For nightly jobs where a
repetition is expensive and nobody waits, take 60.
