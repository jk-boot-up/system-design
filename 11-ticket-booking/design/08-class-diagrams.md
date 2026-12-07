# 08 Class diagrams
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--class-diagrams.dark.svg">
  <img alt="Class diagrams diagram" src="diagrams/class-diagrams--class-diagrams.light.svg">
</picture>
`SimulatedPayments` approves any token except the documented decline and slow tokens; a real provider is one more `PaymentGateway`; the contract is idempotence by key. Tests: 3 unit + 9 integration (including concurrent holds, sold-once under contention, deadlock-free overlapping sets, slow-payment protection).
