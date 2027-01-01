# 0006 From many alerts to one message

## Context

People stop reading alerts when most of them mean nothing. Noise has four sources: a single bad scrape, a value that dances around its limit, one cause with forty symptoms, and two servers that see the same thing.

## Options

| Option | What it gives | What it costs |
|---|---|---|
| Send when a condition becomes true | the fastest | every spike is a message |
| Wait (`for`) before firing | spikes vanish | the message comes later by that time |
| Let the two servers agree who sends | no doubles | consensus between the two halves that were made independent on purpose |
| A router that removes doubles and groups | servers stay independent | one more program, and it must not lose anything |

## Decision

Two places with clear roles.

**The rule** (`AlertRule`) decides whether there is a problem: `for` against spikes, `keepFiringFor` against dancing. The start of an active alert is stored as the series `alert_active_since_seconds`, so a restart does not start the waiting time again.

**The router** (`Router`) decides whether a person must hear of it: it removes the label `replica`, waits a moment for company, sends one message a group, keeps quiet while nothing changes, and lets a cause hide its symptoms.

Delivery is *at least once*. The servers repeat a firing alert every round, so no report needs a queue. The router stores its state after a delivery, not before, and every attempt carries the same key. A page that comes twice is better than one that never comes.

## Consequences

- A total outage is told after about `for` + one rule round + `groupWait`: in the local stack about 15 s, in production settings about 2 min 45 s.
- A report carries an end that lies four rounds ahead. If the server dies, the alert ends by itself; if the router dies, reports continue when it is back.
- The router is a single process. While it is away messages are late, not lost. The always-firing `Watchdog` tells an outside service when the chain is broken.

## When to choose differently

`for: 0s` for things that are never harmless, such as a full disk that takes orders. Several routers that share their state when a delay of a restart (seconds) is too long. Alerts on the speed at which the error budget is used, instead of on causes, once a team has agreed on service levels.
