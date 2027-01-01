# 0008 One program with three roles, JSON between them

## Context
Root, leaf and builder need the same analyzer, the same query classes and the same messages. If the analyzer of the root differs from the one that made the index, words are silently not found.

## Options
| Option | Gives | Costs |
|---|---|---|
| Three projects with a shared library | small programs | three builds, and versions that can differ |
| One program, the role is a setting | one version for everything | each role carries a few classes it does not use |
| Everything in one process | no network | no shards, no copies, nothing to learn about failures |

For the messages: JSON over HTTP, or a binary format such as Protocol Buffers over gRPC.

## Decision
One Spring Boot program; `SEARCH_ROLE` chooses. Between root and leaf JSON over HTTP 1.1, because every message can be read and sent by hand. Virtual threads make one waiting thread for each call cheap.

## Consequences
- The image is the same everywhere, and its start is trained once with a class archive.
- A leaf uses a web framework it hardly needs. It fits into 288 MB here.
- JSON takes processor time in the root, and about 100 bytes for a row. With 2 shards and 20 rows that is 4 KB. With 500 shards it is 500 × 20 × 100 B = **1 MB for each search**, and at 21 000 searches a second 21 GB/s. At that size a binary row of 28 bytes and a level of roots between root and leaves are needed.

## When to choose differently
Beyond some dozens of shards: binary messages and a tree of roots. With separate teams for index and ranking: separate programs, and a test that holds the analyzers together.
