# 04 Database design
Single table `videos` (migration `V1`): `id uuid PK`, `owner_id`, `title`, `status` (CHECK UPLOADING/QUEUED/PROCESSING/READY/FAILED), `source_bytes`, `width`, `height`, `duration_s`, `renditions` (comma list), `attempts`, `lease_until`, `error`, timestamps.
Indexes: `videos_work (created_at) WHERE status IN ('QUEUED','PROCESSING')` is the queue (partial, so it stays tiny however many READY rows exist); `videos_owner (owner_id, created_at DESC)` for "my videos".
Claim: `UPDATE … WHERE id = (SELECT id … WHERE status='QUEUED' OR (status='PROCESSING' AND lease_until < now) ORDER BY created_at FOR UPDATE SKIP LOCKED LIMIT 1) RETURNING *` with `attempts = attempts + 1`, `lease_until = now + lease`.
Object keys: `src/{id}` · `hls/{id}/master.m3u8` · `hls/{id}/poster.jpg` · `hls/{id}/{rendition}/index.m3u8` and `seg_00000.ts`….
Growth: ~1 KB per video row; 10 M videos = 10 GB. Segments: ~1.1 MB/s of media at the ladder's total → see 14.
