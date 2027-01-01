# Flows

## Deciding about a hold

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--deciding-about-a-hold.dark.svg">
  <img alt="Deciding about a hold diagram" src="diagrams/flow-diagrams--deciding-about-a-hold.light.svg">
</picture>

The question about overdue holds comes *after* the refusal. Asking before every hold would add a query to each booking for something that is rarely needed.

## After "pay"

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--after-pay.dark.svg">
  <img alt="After pay diagram" src="diagrams/flow-diagrams--after-pay.light.svg">
</picture>

## At the front desk

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--at-the-front-desk.dark.svg">
  <img alt="At the front desk diagram" src="diagrams/flow-diagrams--at-the-front-desk.light.svg">
</picture>

## The night audit

For each hotel the day ends at six in the morning, local time. A reservation still `CONFIRMED` after its first night is a no-show. The first night stays sold, because
nobody else could use it; the later nights go back on sale. The job runs every five minutes on every node, so a hotel in Tokyo is done long before one in New York.
