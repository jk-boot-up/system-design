# 05 Sequence diagrams
**Upload and transcode**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--sequence-diagrams.dark.svg">
  <img alt="Sequence diagrams diagram" src="diagrams/sequence-diagrams--sequence-diagrams.light.svg">
</picture>
**Playback with a cold cache**: player requests `master.m3u8` → edge miss → one origin request (others wait, `proxy_cache_lock`) → origin checks READY and the whitelist → blob → edge caches 5 min; segments cached 1 year.
**Failure**: ffmpeg error → attempt < 3 → back to QUEUED; attempt 3 → FAILED with the error; an unreadable file → FAILED at once (`unsupported: …`).
