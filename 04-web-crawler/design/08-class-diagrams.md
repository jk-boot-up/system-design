# 08 Class diagrams
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--class-diagrams.dark.svg">
  <img alt="Class diagrams diagram" src="diagrams/class-diagrams--class-diagrams.light.svg">
</picture>
`core/` (Frontier, BloomFilter, UrlNormalizer, LinkExtractor, RobotsRules) is pure Java without HTTP and is tested in isolation; `fetch/` owns everything that touches the network.
