# Sequences

## Two people type at the same time on two servers

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--two-people-type-at-the-same-time-on-two-servers.dark.svg">
  <img alt="Two people type at the same time on two servers diagram" src="diagrams/sequence-diagrams--two-people-type-at-the-same-time-on-two-servers.light.svg">
</picture>

## The answer is lost

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--the-answer-is-lost.dark.svg">
  <img alt="The answer is lost diagram" src="diagrams/sequence-diagrams--the-answer-is-lost.light.svg">
</picture>

If the client does send counters 5 to 9 again, because it did not learn about update 4 in time, the server compares the counter with what it expects from site 2, stores nothing and answers `stored`.

## A server is taken out of service

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-server-is-taken-out-of-service.dark.svg">
  <img alt="A server is taken out of service diagram" src="diagrams/sequence-diagrams--a-server-is-taken-out-of-service.light.svg">
</picture>

## Text that waited in a closed page

A page that opens looks into the browser's storage for unsent edits of this document. It gets a new site from the server for new typing, and sends the old edits first, under their old site. The server allows that because the site belongs to the same user. If two windows find the same edits, both send them, and the second one is a repetition.
