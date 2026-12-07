# 06 Flow diagrams
**Coordinator write**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--flow-diagrams.dark.svg">
  <img alt="Flow diagrams diagram" src="diagrams/flow-diagrams--flow-diagrams.light.svg">
</picture>
**Merging versions**: drop any version whose clock is dominated by another; if one remains → value; if several concurrent remain → siblings; a tombstone participates like a value (so a newer delete removes an older value, a newer value resurrects over an older delete).
**Paste read**: id valid? → store GET → not found or expired → 404; found → 200 JSON; `/raw` → `text/plain; charset=utf-8`, `X-Content-Type-Options: nosniff`, `Content-Security-Policy: sandbox`.
