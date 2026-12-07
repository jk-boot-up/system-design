# File storage and sync: plan
1. Content-defined chunking that survives insertions (the reference chunker, tested against fixed-size chunking). ✅
2. Content-addressed chunk store with per-user proof of possession; filesystem and S3 back ends. ✅
3. Versions as manifests; commit with a base version; conflicted copies; idempotent retries. ✅
4. Per-user gap-free change journal with long poll; list, move, delete, restore, version pruning. ✅
5. Garbage collection safe against concurrent uploads and commits. ✅
6. Deploy and a two-device journey. ✅
7. Open: block-level resumable uploads of a half-sent file (chunks already are), shared folders and permissions, quotas, client-side encryption, a real desktop client with a file-system watcher, push notification instead of long poll, sharding by user, tiered storage for old versions, malware scan.
