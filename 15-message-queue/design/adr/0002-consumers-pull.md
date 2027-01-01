# 0002 Consumers pull, and the broker lets them wait

## Context

Consumers differ: one writes to a search index in bulk, another calls a slow service for each message. Followers are consumers too.

## Options

| Option | What it gives | What it costs |
|---|---|---|
| Push | the lowest delay | the broker must know how much each consumer can take: a window and a timer per consumer; a slow one fills buffers in the broker |
| Pull at fixed intervals | simple, the consumer sets its pace | half the interval as delay on average, or thousands of empty requests |
| **Pull, and a request without data waits at the broker** | the pace of the consumer and the delay of push | open requests: one sleeping virtual thread per reading connection |

## Decision

A fetch names an offset and waits up to 500 ms (followers 200 ms) until there is something. A message wakes the waiting fetches of its partition at once.

An idle consumer sends two requests per second. A consumer that is behind never waits and gets large pieces, up to 8 MB per request: it becomes more efficient when it is late, which is what one wants.

## Consequences

- The broker has no state about consumers except the requests that are open right now.
- The offset in a follower's fetch doubles as its confirmation. With push a separate message would be needed.
- The client is heavier: it knows the leaders, fetches ahead, and balances between partitions.

## When to choose differently

Push is better when consumers are light and numerous, like browsers, or when each message goes to any free worker and should arrive without delay. Then let the consumer grant credit ("I can take 20 more"); this is pull in another form.
