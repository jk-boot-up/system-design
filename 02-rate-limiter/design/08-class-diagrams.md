# 08 Class diagrams
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--class-diagrams.dark.svg">
  <img alt="Class diagrams diagram" src="diagrams/class-diagrams--class-diagrams.light.svg">
</picture>
One 15-scenario conformance suite runs against both `RateLimiter` implementations (same behaviour in memory and in Redis, including 200 parallel callers), which is why the fallback can be trusted to behave like the real thing at a smaller scale.
