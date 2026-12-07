# 10 Event and message catalogue
The **change journal is the event stream**: per user, gap-free, ordered.
| Change | Fields | Produced by | Consumed by |
|---|---|---|---|
| `CREATE` / `EDIT` | seq, path, version, deviceId, time | commit | other devices via `GET /changes?cursor=&wait=` |
| `DELETE` | seq, path | delete | same |
| `RENAME` | seq, from, to | move | same |
| `RESTORE` | seq, path, version | restore | same |
A device stores its cursor and asks for changes after it (long poll up to 25 s). Reading is idempotent and at-least-once safe: the client applies changes by path and version, so a repeat does nothing. A device that has been offline longer than journal retention must rescan with `GET /files` (open item: retention policy; today the journal is kept). Open item: publish the journal to a topic for sharing, search indexing, and notifications (project 05).
