# Status

Everything below was run on 2 January 2027 on the computer described in [results.md](tests/performance/results.md).

| Stage | State |
|---|---|
| Unit tests, clusters inside one process, and clusters of real processes that are killed and frozen | 96 tests, 0 failed |
| Stack, smoke test | Passed: leader killed, leader frozen, controller stopped, all brokers restarted; nothing lost, doubled or out of order |
| Demo | Runs to its end |
| Load test | 20,000 messages a second with a median of 2.2 ms; 207,000 to 341,000 a second at full speed with `acks=all` |
| Documents, decisions, animation | Done |

## Known limits

- There is one controller. While it is away, messages flow, but nobody chooses new leaders.
- A producer notices a frozen leader only after it has waited for an answer: up to 9 seconds without a confirmation.
- A power cut of a whole machine was not tried: all brokers share one computer.
- Kubernetes files are rendered and checked, not applied to a cluster.
