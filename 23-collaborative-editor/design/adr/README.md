# Decision records

| Record | Decision |
|---|---|
| [0001](0001-names-instead-of-positions.md) | Edits name letters (CRDT) instead of carrying positions (operational transformation) |
| [0002](0002-two-sided-tree.md) | Letters hang in a tree with left and right children |
| [0003](0003-one-log-order-per-document.md) | Each document has one ordered log, given its order by a row lock |
| [0004](0004-keep-tombstones-drop-their-text.md) | Tombstones stay for ever, their text does not |
| [0005](0005-undo-is-a-new-edit.md) | Undo makes new edits and concerns only one's own |
| [0006](0006-any-server-serves-any-document.md) | No server owns a document; Redis only gives hints |
| [0007](0007-one-update-on-its-way.md) | JSON over WebSocket, one update on its way for each editor |
| [0008](0008-one-thread-per-document.md) | Spring with virtual threads, one thread for each open document |
