# 0005. Undo makes new edits, and only for one's own

## Context

"Undo" was invented for one person. With several, the last edit of the document is usually somebody else's. And nothing can be rewound, because others have built on it.

## Options

| Option | For | What it costs |
|---|---|---|
| Undo the last edit of the document | Simple | One person destroys another's work by pressing a key |
| Undo one's own, by a flag "deleted or not" for each letter that changes back and forth | A restored letter keeps its name; two undos of the same deletion do no harm | The flag needs a rule for conflicts and a time stamp for each letter |
| Undo one's own, by deleting or typing again | No new kind of edit, no change in the merge | Restored text has new names; two people who undo the same deletion get it twice |

## Decision

Undo makes ordinary edits. Undoing typed text deletes it. Undoing a deletion types the text again next to its tombstone. The page remembers which new letter replaced which old one, so that older entries of the history still find their text.

## Consequences

- Server, log and merge know nothing about undo.
- `anOlderEntryFindsTextThatWasDeletedAndBroughtBack` covers the case that is easily forgotten: type, delete a part, undo twice.
- `twoPeopleWhoUndoTheSameDeletionGetTheTextTwice` documents the price. It is visible at once and repaired by one deletion.
- Letters typed without a pause of 800 ms are undone together.
- The history lives in the page and ends when it is closed.

## When to choose differently

If people often undo each other's bulk deletions, as in a tool for tables or drawings, the flag for each object is worth its price. Objects there are few and large, so a time stamp for each does not matter.
