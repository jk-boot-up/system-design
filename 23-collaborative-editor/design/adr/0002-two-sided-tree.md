# 0002. Letters hang in a tree with left and right children

## Context

Once letters have names, there must be a rule for where a letter stands when several were typed at the same place. All rules considered here converge. They differ in what people see afterwards.

## Options

| Option | For | What it costs |
|---|---|---|
| Fractions as positions: 0.5 between 0 and 1 | Very simple | Words typed at the same place mix; fractions grow long with typing at one place |
| List with left neighbour only (RGA) | Small, well known | Words typed backwards mix. `ConvergenceTest` shows "milk" and "eggs" becoming "emgiglsk" |
| List with left and right neighbour (as in Yjs) | Proven in products, compact | Two names for each run; the rule for placing scans the letters in between and is hard to prove by looking at it |
| Tree with left and right children (in the manner of Fugue) | Words stay whole in both directions; the proof is one sentence: the same facts are the same tree | One name and one bit; placing among siblings needs a walk in the tree |

## Decision

The two-sided tree. A new letter is the right child of its left neighbour if there is room, otherwise the left child of its right neighbour.

## Consequences

- `wordsTypedAtTheSamePlaceDoNotMix` holds forwards and backwards.
- Runs fit naturally: inside a run each letter is the only right child of the one before. Children hang on the ends of runs only, so a run is cut when somebody types into it.
- To find a place among siblings the code may walk down a chain of runs. This happens only when several people typed at exactly the same place, and chains are short because words are runs. An attacker with write access can build long chains; the limit of 400,000 runs bounds the harm.
- Order between two people at the same place depends on their site numbers. It is arbitrary, and it is the same for all.

## When to choose differently

If the content is a list of items that are always added at the end, such as a to-do list or a chat, a left neighbour is enough. If you use a library, take its rule and spend your time elsewhere.
