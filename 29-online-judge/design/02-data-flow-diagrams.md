# Data flows

What moves between the parts, and across which border of trust.

## From source to verdict

```mermaid
flowchart LR
  U[Person] -- source, key --> J[judge-service]
  J -- source --> D[(submission)]
  J -- task with a fair tag --> Q[(run_task)]
  Q -- claimed task --> A[Agent]
  D -- source --> A
  A -- source --> X[Sandbox]
  X -- class files --> A
  A -- class files --> F[(artifact)]
  B[(blob: tests)] -- input and expected --> A
  A -- input only --> X
  X -- output and facts --> A
  A -- verdict for each test --> R[(test_result)]
  R --> V[(submission.verdict)]
  V --> C[(scoreboard_cell)]
```

Two flows matter more than the others. **The expected answers stop at the agent**; the sandbox receives the input and returns the output, and that is all. And **the error output of a program is shown to its
author only for sample tests**. For a hidden test it is stored but not returned, because a program could print the hidden input there and carry it out.

## Borders of trust

```mermaid
flowchart TB
  subgraph Outside
    U[Person with a signed token]
  end
  subgraph Trusted
    J[judge-service] --- D[(PostgreSQL)]
  end
  subgraph Half[Half trusted: may ask, holds one shared secret]
    A[Agent]
  end
  subgraph Hostile[Hostile: assumed to be under attack]
    S[Supervisor, user 0 without rights] --> P[Submission, user 20101]
  end
  U --> J
  A --> J
  A <-->|bounded frames| S
```

| Border | What is checked on arrival |
|---|---|
| Person to judge-service | Signature and end of the token, size of the source, number of waiting submissions, contest rules |
| Agent to judge-service | Runner token, number of the current attempt, that results belong to the task and are complete |
| Sandbox to agent | Length of every field before memory is reserved, number of files, plain file names |
| Submission to supervisor | Output is counted while it is read; class files must be ordinary files, not links |

## Size of the flows

A test input of the largest problem is about one megabyte. An agent fetches a blob once by its SHA-256 and keeps up to 20 MB of them. Because the name is the content, a kept blob can never be out of date: a corrected
test is a new name.
