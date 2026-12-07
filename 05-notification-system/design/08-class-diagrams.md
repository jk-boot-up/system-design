# 08 Class diagrams
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--class-diagrams.dark.svg">
  <img alt="Class diagrams diagram" src="diagrams/class-diagrams--class-diagrams.light.svg">
</picture>
`Channel` (EMAIL, SMS, PUSH) is an enum; `Records` holds the row types. A real provider is one more `ChannelProvider` implementation; it must throw `PermanentException` for bad addresses and `RetryableException` for everything transient, which is the entire contract with the dispatcher.
