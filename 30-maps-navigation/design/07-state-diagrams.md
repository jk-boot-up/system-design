# States

## Traffic, as a navigation node sees it

```mermaid
stateDiagram-v2
  [*] --> usual: started, no report yet
  usual --> live: a report arrives
  live --> fading: newest report older than 60 s
  fading --> live: a new report
  fading --> usual: older than 15 min
```

The state is part of every answer. It is not stored: it follows from the age of the newest report.

## A partition of the aggregator

```mermaid
stateDiagram-v2
  [*] --> reading: assigned, seek to five minutes ago
  reading --> publishing: the end seen at the start is reached
  publishing --> publishing: every 5 s, whole regions
  reading --> [*]: taken away
  publishing --> [*]: taken away, memory dropped
```

While reading, nothing is published. A half-read window would look like a city whose cars had vanished.

## A vehicle in the matcher

```mermaid
stateDiagram-v2
  [*] --> filling: first position
  filling --> matching: nine positions
  matching --> filling: seven settled, four stay as context
  filling --> filling: gap over 30 s, begin anew
  filling --> [*]: silent for 5 min
```

## A closure

```mermaid
stateDiagram-v2
  [*] --> active: PUT with a new id, 201
  active --> active: same PUT again, 200
  active --> ended: DELETE, 204
  ended --> ended: DELETE again, 204
```

A closure that has ended is not opened again under its old name: a PUT then answers 409. The history of an id stays readable.
