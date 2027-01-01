# Data flows

What moves between the parts, and across which border of trust.

## From source to verdict

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--from-source-to-verdict.dark.svg">
  <img alt="From source to verdict diagram" src="diagrams/data-flow-diagrams--from-source-to-verdict.light.svg">
</picture>

Two flows matter more than the others. **The expected answers stop at the agent**; the sandbox receives the input and returns the output, and that is all. And **the error output of a program is shown to its
author only for sample tests**. For a hidden test it is stored but not returned, because a program could print the hidden input there and carry it out.

## Borders of trust

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--borders-of-trust.dark.svg">
  <img alt="Borders of trust diagram" src="diagrams/data-flow-diagrams--borders-of-trust.light.svg">
</picture>

| Border | What is checked on arrival |
|---|---|
| Person to judge-service | Signature and end of the token, size of the source, number of waiting submissions, contest rules |
| Agent to judge-service | Runner token, number of the current attempt, that results belong to the task and are complete |
| Sandbox to agent | Length of every field before memory is reserved, number of files, plain file names |
| Submission to supervisor | Output is counted while it is read; class files must be ordinary files, not links |

## Size of the flows

A test input of the largest problem is about one megabyte. An agent fetches a blob once by its SHA-256 and keeps up to 20 MB of them. Because the name is the content, a kept blob can never be out of date: a corrected
test is a new name.
