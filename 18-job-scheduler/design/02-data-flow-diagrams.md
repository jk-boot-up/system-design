# 02 Data flow

## From definition to effect

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--from-definition-to-effect.dark.svg">
  <img alt="From definition to effect diagram" src="diagrams/data-flow-diagrams--from-definition-to-effect.light.svg">
</picture>

Three things are worth noticing.

- **Payloads stay out of the wheel.** A timer holds an identifier, a shard number and a time. A million timers are a matter of 100 megabytes and not of gigabytes.
- **The definition is copied when it fires.** The task row has its own payload and limits. An owner who changes the job at noon does not change the run that started at eleven.
- **The outcome goes back, the result does not.** The scheduler stores whether it worked and up to 2000 characters of error text. Results belong to the target.

## Control data

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--control-data.dark.svg">
  <img alt="Control data diagram" src="diagrams/data-flow-diagrams--control-data.light.svg">
</picture>

## What is personal or secret

Payloads can hold anything the owner puts there. They are visible to the owner's tenant and to every worker. Error texts come from handlers and can repeat parts of the input. Both are deleted with the history after seven days. Access tokens are kept in memory as hashes only.
