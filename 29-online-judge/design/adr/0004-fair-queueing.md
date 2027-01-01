# 0004 Fair order by virtual start time

## Context

One person can send sixty programs with a script. In a plain queue everybody who comes later waits for all of them. Contest work should also go before practice, and repeated judging should go last, but nothing may wait for ever.

## Options

| Option | For | Against |
|---|---|---|
| First in, first out | Simple, one index | One script holds up everybody |
| Priority classes | Contest before practice | Practice starves during a long contest; unfair inside each class |
| A hard limit for each person | Simple protection | Wastes free machines; the limit is wrong at most times |
| Round robin over people | Fair in numbers | A task of ten tests counts like one of a single test; needs a list of people with work |
| **Start-time fair queueing** | Fair by cost, weights, no starving, one sorted index | Needs an estimate of the cost and a clock for each person |

## Decision

Every submission gets the tag `start = max(clock of the queue, finish tag of the person)` and moves that person's finish tag by `cost ÷ weight`. The smallest tag runs next. The cost is one unit for compiling and one for each test. Weights are 4 for contests, 1 for practice and ½ for judging again.

The cost of the **whole submission** is booked when it arrives, and its test tasks take over the tag of its compilation. An earlier version booked each task when it was created. Then a person with thirty programs had all thirty compiled before the earliest got a verdict, and thirty compiled programs lay around. Tests are paid for in advance now, and a program
that was started is finished.

Measured here: with thirty programs of one person waiting, somebody else's single program had its verdict after **@ANA@ s**; the last of the thirty after @GREG@ s.

## Consequences

- The order needs no list of active people and no background job. It is two lines of arithmetic in one SQL statement and one index.
- A person's row in `fair_flow` is a lock, but only among that person's own requests.
- The clock row may lag for a moment, because a busy claim skips it. The next claim corrects it. Fairness is a matter of many tasks, so this does not show.
- Several accounts give several shares. The answer to that is registration, not the queue.

## When to choose differently

If all work comes from a few known teams, fixed shares of machines for each are easier to explain. If tasks are so short that a write for each costs more than the task, keep the order in memory in one dispatcher.
