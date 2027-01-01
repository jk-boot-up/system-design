# System, modules, services

## The system and its surroundings

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--the-system-and-its-surroundings.dark.svg">
  <img alt="The system and its surroundings diagram" src="diagrams/system-module-service-diagrams--the-system-and-its-surroundings.light.svg">
</picture>

## Modules of editor-service

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--modules-of-editor-service.dark.svg">
  <img alt="Modules of editor-service diagram" src="diagrams/system-module-service-diagrams--modules-of-editor-service.light.svg">
</picture>

| Module | Knows about | May not know about |
|---|---|---|
| `core` | letters, runs, names | Spring, SQL, JSON, threads |
| `store` | SQL, the binary form | connections |
| `bus` | Redis | what the messages mean |
| `session` | the order of events for one document | sockets, HTTP |
| `api` | sockets, tokens, HTTP | how text merges |

## Why one service

Opening, editing, sharing and presence all belong to the same document and change together. Two services would share one table or call each other on every key press. What would be split off is what has another rhythm: search, export, comments, notifications. Each reads the log and never writes to it.
