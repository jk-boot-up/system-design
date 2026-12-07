# 0006 Disconnect slow consumers
**Accepted.** A client that cannot keep up would make the server buffer without bound or block other sends. After 5 s of blocked sending or 512 KiB buffered, the connection is closed (`SESSION_NOT_RELIABLE`); the client reconnects and syncs from its last `seq`. Dropping the connection is safe precisely because the message log is the source of truth.
