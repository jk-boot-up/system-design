# 04 Database design
| Table | Purpose | Key points |
|---|---|---|
| `accounts` | per user: `cursor` (last journal number) | the row lock serialises one user's commits |
| `chunks` | global chunk index: `hash` (SHA-256 hex), `size`, `created_at`, `last_used_at` | existence ⇒ bytes exist in object storage |
| `owner_chunks` | `(owner, hash)`: the user has proven possession | FK to `chunks` with cascade; the commit check and the download check |
| `files` | `(owner, path)` unique; `current_version`, `deleted`, `size`, `manifest_hash` | deleted files keep their row (a tombstone) so history and "recreate" work |
| `versions` | `(file_id, version)`; `hashes text[]` (the manifest), `sizes int[]`, `device` | GIN index on `hashes` so GC can ask "who references this chunk" |
| `changes` | `(owner, seq)` journal: path, version, deleted, size | `seq` comes from `accounts.cursor`, so it is gap-free |

`manifest_hash` = SHA-256 of the ordered chunk hashes; equal manifests mean equal content for clients using the same chunker, and it makes retries idempotent.
Why arrays for manifests: a manifest is always read and written whole; a row per chunk would multiply rows by ~1000 for a 1 GB file. Past tens of thousands of chunks per file, move manifests to object storage and keep only their hash in the row (open).
Object keys: `chunks/<first two hex>/<hash>`.
Growth per user: files and versions are ~1 KB each plus ~100 bytes per chunk reference.
