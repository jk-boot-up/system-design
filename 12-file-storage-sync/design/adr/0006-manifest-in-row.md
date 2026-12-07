# 0006 Chunk lists live in the version row as arrays
**Accepted.** A manifest is read and written whole. One row per chunk would turn a 1 GB file into ~1000 rows per version. A GIN index on the array answers "is this chunk referenced?" for GC. Limit 20 000 chunks per file; beyond that store the manifest as an object and keep its hash.
