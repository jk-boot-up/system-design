# Measured results

**Machine.** Apple M2 (arm64), 8 cores, 8 GB; Docker with 4 virtual processors and 3.8 GB. Measured on 1 January 2027 while other builds ran on the same computer, so the numbers are low rather than high, and differences under about 20 % mean nothing.

## One node beside Redis
`./run.sh yardstick`: `redis-benchmark`, 50 connections, 100,000 random keys, values of 400 bytes. Both servers have 2 processors and 512 MB. A warm-up round before is not counted.

| | Pipeline | SET per second | p50 | GET per second | p50 |
|---|---|---|---|---|---|
| Our node | 1 | 69,832 | 0.36 ms | 65,963 | 0.36 ms |
| Redis 8.4.8 | 1 | 75,245 | 0.34 ms | 76,355 | 0.34 ms |
| Our node | 16 | 542,299 | 0.54 ms | 808,735 | 0.50 ms |
| Redis 8.4.8 | 16 | 727,008 | 0.91 ms | 734,754 | 0.56 ms |
