# 06 Flow diagrams
**Choosing the ladder**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--flow-diagrams.dark.svg">
  <img alt="Flow diagrams diagram" src="diagrams/flow-diagrams--flow-diagrams.light.svg">
</picture>
**Playback request check**: video READY? → name matches the whitelist regex (`master.m3u8`, `{rendition}/index.m3u8`, `{rendition}/seg-NNNNN.ts`) → else 404; no path is ever joined from user text.
**Retry decision**: unsupported → FAILED; transient and attempts < 3 → QUEUED; otherwise FAILED. A worker that dies is recovered by lease expiry (30 min), not by a decision.
