# 0004. Tombstones stay, their text does not

## Context

A deleted letter may still be the parent of a letter that somebody typed offline and has not sent yet. If it were gone, that letter would have no place. But keeping everything makes documents grow for ever.

## Options

| Option | For | What it costs |
|---|---|---|
| Keep deleted letters with their text | Undo and history are easy | Size; text that people deleted is still sent to everybody |
| Keep the place, drop the text, join neighbours | Small; deleted text really disappears from the document | A record for each deleted run, for ever |
| Remove tombstones when all have seen the deletion | Smallest | Nobody can know who "all" are: a laptop in a drawer counts. Its edits would be refused |
| Start a new generation of the document now and then | Clean | Edits of the old generation must be translated or refused |

## Decision

Keep the place, drop the text at once, and join tombstones that were typed as one run.

## Consequences

- In the simulation with 300,000 key presses, 41,992 letters are deleted. The document takes 18 MB of memory and 871 KB as a snapshot, for 216,016 letters of text. That is affordable.
- Deleted text leaves the snapshot with the next one and the log when that is cut, so after about a thousand further updates it exists only in backups.
- A document with many tiny corrections consists of many runs. The limit is 400,000; the runbook tells what to do.
- Undo cannot bring a tombstone back; see [0005](0005-undo-is-a-new-edit.md).

## When to choose differently

If offline time has an agreed limit, for example a week, tombstones older than that can be removed, and clients that were away longer get a fresh copy and are told so. For a document that is a stream of changing values rather than a text, generations are the better tool.
