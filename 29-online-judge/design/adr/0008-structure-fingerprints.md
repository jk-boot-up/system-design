# 0008 Copies are found by the structure of the program

## Context

Copying ruins a contest. Those who copy change names, comments and spacing. Comparing every pair of programs in full is slow: 5 000 accepted programs for one problem are 5 000 × 4 999 ÷ 2 ≈ 12.5 million pairs.

## Options

| Option | For | Against |
|---|---|---|
| Hash of the text | Trivial | One changed space hides the copy |
| Edit distance between texts | Finds small changes | Every pair, quadratic in length; renaming defeats it |
| **Fingerprints of tokens, thinned by winnowing** | Names and comments do not matter; an index finds candidates; a guarantee for long shared parts | Short programs look alike by nature |
| Comparing syntax trees | Survives reordered statements | A parser for each language |
| A learned model | May see paraphrases | Nobody can explain the accusation |

## Decision

Names become `v`, numbers `n`, strings `s`; keywords and signs stay. Every run of 12 tokens gets a hash, and of every 8 neighbouring hashes the smallest is kept. Two programs that share 19 tokens in a row (12 + 8 − 1) therefore share a kept hash for certain, while only about 2 in 9 hashes are stored. An index from hash to program finds pairs without comparing everybody.

Hashes that more than a third of the people share are ignored, if there are at least nine people: everybody reads input in the same way.

## Consequences

- The report shows pairs and a degree of likeness. **It never acts.** On an easy problem, honest programs are alike.
- Reordered functions are still found, because each part has its own hashes. Rewritten logic is not.
- Java and Python programs are not compared with each other.

## When to choose differently

If accusations have consequences, as in an exam, add a comparison of syntax trees and let two people look at every pair. If problems are so short that all solutions look alike, look at how the program came about: times of sending, earlier attempts, the same mistakes.
