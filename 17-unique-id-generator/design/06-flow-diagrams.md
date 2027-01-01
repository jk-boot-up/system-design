# Flow diagrams

## The decision inside the generator
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--the-decision-inside-the-generator.dark.svg">
  <img alt="The decision inside the generator diagram" src="diagrams/flow-diagrams--the-decision-inside-the-generator.light.svg">
</picture>

Three different troubles are handled by the same line, `max(last + 1, now)`: two calls in one millisecond, a full sequence, and a clock that went back.
The order of the checks matters little; what matters is that both lie before the compare-and-set, and that a refused call changes nothing. So a clock that was wrong
for a moment leaves no trace.

## What the lease keeper does every ten seconds
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--what-the-lease-keeper-does-every-ten-seconds.dark.svg">
  <img alt="What the lease keeper does every ten seconds diagram" src="diagrams/flow-diagrams--what-the-lease-keeper-does-every-ten-seconds.light.svg">
</picture>

"No answer" needs no special care. Either the database did not get the message, then nothing has changed; or it did, then more time is reserved than we know, and it is
wasted.

## Which kind should a caller choose?
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--which-kind-should-a-caller-choose.dark.svg">
  <img alt="Which kind should a caller choose? diagram" src="diagrams/flow-diagrams--which-kind-should-a-caller-choose.light.svg">
</picture>
