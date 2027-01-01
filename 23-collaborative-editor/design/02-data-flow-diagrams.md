# Data flows

## An edit, from one browser to another

What is stored is drawn solid, what may be lost is dotted. The text itself reaches the second server through the database only; the message bus carries a number.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--an-edit-from-one-browser-to-another.dark.svg">
  <img alt="An edit, from one browser to another diagram" src="diagrams/data-flow-diagrams--an-edit-from-one-browser-to-another.light.svg">
</picture>

## Opening a document

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--opening-a-document.dark.svg">
  <img alt="Opening a document diagram" src="diagrams/data-flow-diagrams--opening-a-document.light.svg">
</picture>

## Which data goes where

| Data | Browser memory | Browser storage | Server memory | PostgreSQL | Redis |
|---|---|---|---|---|---|
| Text and tree | while open | no | while somebody has it open, and 30 s longer | snapshot and log | never |
| Unsent edits | yes | yes | no | no | never |
| Undo history | yes | no | no | no | never |
| Cursors and names | yes | no | yes, as a lease of 30 s | no | passing through |
| Roles | own role | no | role at the door, checked again when it changes | yes | never |

Text never passes through Redis. That keeps the bus small, and it means one place less in which somebody's letter can be read.
