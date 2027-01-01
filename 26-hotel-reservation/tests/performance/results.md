# Results

Measured on 1 January 2027, by one run of `./run.sh load` on the stack of `deploy/compose/compose.yaml`.

- **Machine:** Apple M2, 8 cores, 8 GB. Docker's virtual machine had 4 processors and 4 GB. Load generator, both nodes, PostgreSQL, Redis and the payment simulator shared this one computer.
- **Method:** closed loop. 32 guests, about 12 seconds per part after 8 seconds of warm-up; each guest sends the next request when the last answer has arrived. Each hold uses a new guest and a new key; the request for the guest's token comes before it and is not counted, but it takes time in the loop. Half of the guests, at random, use each node.

## Over HTTP, two nodes

| Part | Requests a second | p50 | p95 | p99 |
|---|---|---|---|---|
| Searching only | 1,252 | 19.6 ms | 59.3 ms | 97.7 ms |
| Booking, 20 room types and 100 nights: hold | 190 | 53.0 ms | 138.2 ms | 184.2 ms |
| … the payment that follows | 190 | 79.3 ms | 195.4 ms | 249.1 ms |
| Booking, everybody wants the same two nights: hold | 166 | 70.5 ms | 195.9 ms | 331.6 ms |
| … the payment that follows | 166 | 90.9 ms | 222.8 ms | 332.3 ms |
| Usual mix: search | 1,020 | 19.8 ms | 68.2 ms | 139.4 ms |
| Usual mix: hold | 20 | 67.0 ms | 144.9 ms | 208.2 ms |
| Usual mix: pay | 20 | 87.4 ms | 166.1 ms | 211.7 ms |

No request failed. In the part with the same two nights all 2,000 rooms were sold, and the last 4 guests got `409 SOLD_OUT`: not one room more, not one less. The audit at the end found no difference between counters and reservations.

## The strategies, inside one node

3,000 attempts for the same three nights, 8 at a time, without HTTP, on the laboratory's tables.

| Strategy | Rooms | Attempts a second | p50 | p99 | Retries | Promised |
|---|---|---|---|---|---|---|
| Pessimistic | plenty | 911 | 4.1 ms | 53.6 ms | 0 | 3,000 |
| Optimistic | plenty | 1,145 | 0.8 ms | 163.4 ms | 1,106 | 3,000 |
| Conditional | plenty | 2,180 | 2.8 ms | 14.5 ms | 0 | 3,000 |
| Pessimistic | 100 | 6,493 | 1.2 ms | 5.2 ms | 0 | 100 |
| Optimistic | 100 | 13,888 | 0.2 ms | 5.2 ms | 50 | 100 |
| Conditional | 100 | 10,714 | 0.6 ms | 5.2 ms | 0 | 100 |

One run, always in this order, so the pessimistic strategy went first on colder code; and runs of one to three seconds vary. Read the table for the shape: the optimistic strategy repeated 1,106 of its tries and has the longest tail, and the conditional
update needs no repetition. A comparison to a few percent would need many runs in changing order.

## What limits them

One hot night costs 13 % of the bookings (190 → 166), although all of them then stand in line for the same two rows. So the row is not the main limit at this load. A booking is two HTTP requests, three commits and a payment that the simulator
writes to disk; and everything shares one processor. How much each of these takes was not separated.

## Memory after the load

| Container | Used | Limit |
|---|---|---|
| node-1, node-2 | 344 MB, 341 MB | 384 MB each |
| PostgreSQL | 156 MB | 320 MB |
| Redis | 12 MB | 160 MB |
| Payment simulator | 88 MB | 128 MB |
