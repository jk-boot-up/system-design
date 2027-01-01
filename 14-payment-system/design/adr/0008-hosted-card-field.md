# ADR 0008: The provider's card field

## Context

A shopper has to type a card number somewhere. Every system that touches it falls under the card industry's security standard, with audits, network separation and key handling, and becomes worth attacking.

## Options

| Option | Who sees the number | What it costs |
|---|---|---|
| The shop's own form, the number goes through our API | Shop, we, provider | The full standard for the shop and for us. One log line with a body is an incident |
| We build a card vault | We, provider | The full standard for us, but the freedom to change the provider for a stored card |
| Send the shopper to the provider's page | Provider only | The shopper leaves the shop; some do not come back |
| **A frame with the provider's page inside the shop's page** | Provider only | Styling is limited; the shop's page still has to be protected, because a script in it could cover the frame with a false one |

## Decision

The frame. The page inside sends the number to its own origin, gets a token and hands it to the shop's page with `postMessage`, addressed to that one origin. The API accepts only something that looks like a token, `tok_` and letters, and refuses the rest without repeating it.

## Consequences

- We have no number to lose, to log or to delete.
- The token works only at this provider. Changing the provider needs an export from vault to vault, which providers do among themselves.
- The content security policy is part of the design: the shop's page allows frames only from the provider and scripts only from itself.
- The browser check shows that the shop's script cannot read the frame.

## When to choose differently

With several providers and enough volume to route each payment to the cheapest or healthiest one, an own vault pays for its audits; put it into its own small service with its own network. For a first version or a donation page, the provider's own page is less work and just as safe.
