# 06 Flow diagrams

## What happens to a bid

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--what-happens-to-a-bid.dark.svg">
  <img alt="What happens to a bid diagram" src="diagrams/flow-diagrams--what-happens-to-a-bid.light.svg">
</picture>

The early refusal needs no lock and no query. It is safe although the price in memory may be old: prices only rise, so a bid that is too low for an old price is too low for the present one as well. Everything else must wait for the row, because only there is it certain who was first.

## What the rules decide

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--what-the-rules-decide.dark.svg">
  <img alt="What the rules decide diagram" src="diagrams/flow-diagrams--what-the-rules-decide.light.svg">
</picture>

The second picture is `BidRules.place`, line by line. It has no access to a clock, a database or a lock, so a test can try hundreds of thousands of cases in a second.

The rules see the locked row, the bids of the batch in their order, and one time from the database. They read nothing else and change nothing outside. That is why they can be tested with thousands of random bids and no database at all.
