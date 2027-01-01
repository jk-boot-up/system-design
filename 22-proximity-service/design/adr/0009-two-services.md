# 0009: Places and friends are two services

Status: accepted

## Context

Both features say "what is near me", and it is tempting to answer both from one index. They differ in everything but the word:

| | Places | Friends |
|---|---|---|
| Things that move | 0.1 % a day (assumed) | all, every 30 seconds |
| Who asks about whom | everybody about everything | one person about 40 people |
| Work | search in an index | fan-out of messages |
| State in a node | the same copy in each, about 100 bytes for each place | open connections, different in each |
| Loss of a node | the others take over at once | its phones must connect again |
| Secrecy | public | the most sensitive data there is |

## Options

| Option | What it costs |
|---|---|
| One service, one index for both | Each friend query searches all people around and drops strangers; exact positions of everybody sit in the memory of each node |
| One service, two modules | One deployment; a release of the search closes all WebSockets |
| **Two services** | Two builds, two pipelines, twenty lines of geometry and the token check exist twice |

## Decision

Two services with a database each and no shared library. For 40 friends no index is needed: computing 40 distances is less work than one search, which computes 47 in our dense city and has to find them before.

## Consequences

- Each can scale by its own measure: places by searches, friends by connections and deliveries.
- The friends service never receives a search, and the places service never learns who somebody is.
- Locally both use one PostgreSQL server, with a database and a user for each; neither can connect to the other's.

## When to choose differently

A team of three that starts with a thousand users should build one service with two modules and cut it when a release of one disturbs the other.
