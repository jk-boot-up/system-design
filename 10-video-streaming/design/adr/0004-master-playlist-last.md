# 0004 Write the master playlist last, flip READY after
**Accepted.** Objects in S3 are visible when written; a reader could otherwise fetch a master that points to renditions not yet uploaded. The master is the last object and the READY row update follows it; playback also checks READY, so both gates must be open.
