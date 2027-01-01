# Event catalogue

Each bucket has a change feed: `GET /{bucket}?events&after={cursor}`. Consumers ask again with the cursor `next` from the last answer. Thumbnails, search indexes and copies in another region can be
driven from it.

| Type | Meaning | Fields |
|---|---|---|
| `ObjectCreated` | a PUT or a completed upload was committed | `key`, `versionId`, `size`, `etag`, `at`, `cursor` |
| `ObjectDeleted` | the object is hidden or gone | the same; `versionId` is the marker in buckets with versions, otherwise the version that was removed |
| `VersionDeleted` | one version was removed for good | the same |

**Nothing is lost.** The event is written in the transaction of the change: both exist or neither.

**Nothing is passed over.** Numbers from a sequence are given out before the commit, so number 6 can become visible before number 5. A reader that remembers 6 would never see 5. The feed therefore orders by transaction
and shows only events whose transaction is older than every one still running. A long transaction delays the feed; it never makes a hole.

**It may come twice.** A consumer that dies before it stores its cursor reads the same events again. It should remember the highest `versionId` per key: versions of one key rise in the order of the commits, so an event with
a smaller or equal number is old.

Events are kept for 7 days. There is no push; whoever needs one puts a small reader in front of a message queue.
