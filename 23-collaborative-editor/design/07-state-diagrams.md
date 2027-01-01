# States

## The connection of an editor

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--the-connection-of-an-editor.dark.svg">
  <img alt="The connection of an editor diagram" src="diagrams/state-diagrams--the-connection-of-an-editor.light.svg">
</picture>

Typing is possible in every state but `refused`. A growing, random wait matters when a server with thousands of clients dies: without it they all return in the same instant.

## One edit, seen by its author

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--one-edit-seen-by-its-author.dark.svg">
  <img alt="One edit, seen by its author diagram" src="diagrams/state-diagrams--one-edit-seen-by-its-author.light.svg">
</picture>

## A letter

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-letter.dark.svg">
  <img alt="A letter diagram" src="diagrams/state-diagrams--a-letter.light.svg">
</picture>

There is no way back from `deleted`. Undoing a deletion types the text again under new names. That is what makes deleting safe to repeat and to reorder: a state that is only ever left in one direction needs no rule for conflicts.

## A document on a server

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-document-on-a-server.dark.svg">
  <img alt="A document on a server diagram" src="diagrams/state-diagrams--a-document-on-a-server.light.svg">
</picture>
