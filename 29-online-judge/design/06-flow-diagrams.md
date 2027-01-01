# Flows

## From facts to a verdict

The order of the questions matters. A program that is stopped for its memory also has a bad exit code and unfinished output; its author should read the cause, not the last symptom.

```mermaid
flowchart TD
  S[Facts of a run] --> O{Too much output?}
  O -- yes --> OL[OUTPUT_LIMIT]
  O -- no --> M{Stopped for memory,<br/>or Java heap full?}
  M -- yes --> ML[MEMORY_LIMIT]
  M -- no --> T{Stopped by time, or<br/>processor time above the limit?}
  T -- yes --> TL[TIME_LIMIT]
  T -- no --> E{Exit code 0?}
  E -- no --> RE[RUNTIME_ERROR]
  E -- yes --> C{Checker: same answer?}
  C -- no --> WA[WRONG_ANSWER]
  C -- yes --> AC[ACCEPTED]
```

## When a run is repeated

```mermaid
flowchart TD
  R[Run ended] --> A{Ended by itself?}
  A -- yes --> B{Processor time over the limit<br/>and under the kill line?}
  B -- no --> D[Take it]
  B -- yes --> C{Fewer than 3 runs?}
  C -- yes --> X[Run again, the best counts]
  C -- no --> D
  A -- stopped by the clock --> E{Little processor time used,<br/>and only one run so far?}
  E -- yes --> X
  E -- no --> D
  A -- stopped by processor, memory or output --> D
```

The kill line lies a quarter above the limit. A run that ends in between gives a real number, which can be compared with a repeated run. A run that needs far more is not repeated: that would cost three times the machine for the most expensive programs.

## When a verdict is final

```mermaid
flowchart TD
  N[Result of a chunk arrives] --> F{A test failed?}
  F -- yes --> K[Cancel all chunks above]
  F -- no --> W
  K --> W{Is a chunk still open that<br/>starts below the lowest failure?}
  W -- yes --> P[Wait]
  W -- no --> V[Verdict of the lowest failing test,<br/>or ACCEPTED]
```
