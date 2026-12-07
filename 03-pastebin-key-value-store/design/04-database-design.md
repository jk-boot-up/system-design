# 04 Data design
**Ring.** `SHA-256(nodeId#i)` for i < 128 virtual points per node; key position = `SHA-256(key)` first 8 bytes.
**Version.** `{value|null, vectorClock "a:3,b:1", expiresAtMs (0 = never), writtenAtMs}`; `null` value = tombstone. Per key a node keeps the set of non-superseded versions.
**Hint.** `{target node, key, version}` in a bounded queue (100,000).
**Paste** (JSON under `paste:{id}`): `{content, language, createdAt, expiresAt, deleteTokenHash, sizeBytes}`. Id: 12 Base62 characters from `SecureRandom` (62¹² ≈ 3.2·10²¹).
**Keys:** `[A-Za-z0-9:._-]{1,256}`; values up to 1,048,576 characters.
