# 0005 Processor time decides, and a near miss is run again

## Context

"Time limit exceeded" must say something about the program and not about the machine. But machines are shared: a neighbour takes the processor, a virtual machine is moved, caches are cold. The same program took a wall time of 115 ms on a quiet computer and 437 ms beside eight busy loops (median of eight runs), while its processor time went from 110 to 166 ms. So processor time suffers as well, by half, where the clock shows nearly four times as much.

## Options

| Option | For | Against |
|---|---|---|
| Wall time | What people feel | Measures the neighbours too; a correct program fails on a busy evening |
| **Processor time, with a generous clock behind it** | Waiting for the processor does not count | Cache and frequency effects remain; programs that sleep need the clock |
| Counting instructions | Nearly the same every time | Needs hardware counters, which most virtual machines hide; people cannot relate to the number |
| One whole machine for each run | Very even | Costs many times more, and most of it idles |

## Decision

The verdict compares user plus system time with the limit. The clock stops a program only after three times the limit plus two seconds, which catches programs that wait.

A program is killed a quarter **above** the limit, not at it. A run that ends in between gives a real number. It is repeated, at most three runs in all, and the best one counts, because noise makes a program slower and never faster. A run far above the limit is not repeated.

Each sandbox has one core and runs one program at a time.

## Consequences

- A correct program close to the limit gets the same verdict on most days. For a program exactly at the limit no method gives that; problem authors should leave a factor of two to the intended solution.
- Limits differ for each language, as a factor and a start allowance. That is a rough justice, and it is written next to the problem.
- A repeated run costs up to 2.5 times the limit more. Only programs within a quarter above the limit cause it.

## When to choose differently

If you run your own machines without virtualisation, count instructions and fix the frequency of the processor. If you judge programs by what a user feels, as in a competition for web servers, measure wall time on machines with nothing else on them.
