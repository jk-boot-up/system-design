# Runbooks

Commands are for the local stack. In a cluster, replace `docker compose -f deploy/compose/compose.yaml` by `kubectl -n collaborative-editor`.

## Edits are not stored

People see "not stored yet" counting up. Nothing is lost as long as their pages stay open; even a closed page keeps its text in the browser.

1. Is the database there? `docker compose -f deploy/compose/compose.yaml exec postgres pg_isready -U editor`
2. Who holds a lock? `SELECT pid, state, wait_event_type, now() - xact_start AS age, left(query, 80) FROM pg_stat_activity WHERE xact_start IS NOT NULL ORDER BY age DESC;`
   A statement of the service ends by itself after 5 seconds and a wait for a lock after 3. An old transaction comes from somewhere else: end it with `pg_terminate_backend`.
3. Afterwards nothing has to be repaired. Clients send again, and repeated edits are recognised.

## Others see edits only after two seconds

That is exactly how it looks without the bus. Check `editor_bus_connected` and `docker compose -f deploy/compose/compose.yaml ps redis`. Redis holds no data, so it can be restarted at any time. Servers connect and subscribe again by themselves.

## Servers are full

`editor_refused_connections_total` grows, and people read "connecting" for longer than usual. Those who are in go on working.

1. Compare `editor_connections` of all servers. If only some are full, the load balancer does not choose the one with the fewest connections.
2. If all are full, start more servers. New connections go there by themselves.
3. Do not simply raise `EDITOR_MAX_CONNECTIONS`. Each connection takes about 120 KB of the heap, and a heap that is full ends the server with everybody on it. Raise the memory first.

## A snapshot is damaged

The service opened the document from the older snapshot and the log, and people noticed nothing. But bytes changed on their way or at rest, so take it seriously.

1. Find it in the log line `snapshot … of document … cannot be read`.
2. Keep a copy: `CREATE TABLE evidence AS SELECT * FROM document_snapshot WHERE document_id = '…';`
3. Delete the damaged row only. The next 500 updates write a new one. Until there are two again, the log is not cut.
4. Check the disk and `SHOW data_checksums;`.

If the older snapshot is damaged too, the document does not open. The rest is in the backups: restore the two tables for this document up to the last good number.

## One document is slow, all others are fast

Many writers or many readers on one document. `SELECT id, head_seq, updated_at FROM document ORDER BY updated_at DESC LIMIT 10;` and twice again after ten seconds shows which number runs fastest. Relief at once: make people viewers who only watch. In the long run: see the section on hot documents in [Capacity](14-capacity-and-performance.md).

## A document has become too large

The author sees `document-too-large`. `GET /api/v1/documents/{id}/statistics` tells whether it is letters or runs. Many runs with few letters means years of small corrections. Copying the text into a new document leaves all tombstones behind; the undo history and the sites of the old one end with it.

## Rolling out

One server at a time. Watch `editor_closed_total{code="1012"}` rise and `editor_connections` move to the others, and wait until connections are level before the next one. If the new version cannot read what the old one wrote, `editor_snapshots_damaged_total` rises at once: stop and roll back. The old snapshot is still there.

## Restoring the database to an earlier moment

After a restore, some editors have read further than the database goes. The server notices a number that is too high and sends the whole document. Text that those people typed and that was stored after the backup is then gone from their screens too. So before opening the doors, tell people to copy what they have.
