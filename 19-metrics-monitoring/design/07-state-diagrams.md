# 07 State diagrams

## An alert in a rule

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--an-alert-in-a-rule.dark.svg">
  <img alt="An alert in a rule diagram" src="diagrams/state-diagrams--an-alert-in-a-rule.light.svg">
</picture>

A rule with `for: 0s` goes to FIRING in its first round. RESOLVED is kept for 15 minutes so that the end can still be reported when the router was away.

## The samples of two hours

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--the-samples-of-two-hours.dark.svg">
  <img alt="The samples of two hours diagram" src="diagrams/state-diagrams--the-samples-of-two-hours.light.svg">
</picture>

Each arrow is a step after which a crash is safe. Between Closed and Block the samples are still in the log.

## A group in the router

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-group-in-the-router.dark.svg">
  <img alt="A group in the router diagram" src="diagrams/state-diagrams--a-group-in-the-router.light.svg">
</picture>

A group that ends is forgotten completely. If it comes back, its message numbers start at the current time, so they never repeat an old key.
