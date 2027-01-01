# 08 Classes

## The store
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--the-store.dark.svg">
  <img alt="The store diagram" src="diagrams/class-diagrams--the-store.light.svg">
</picture>
`Segment` has no lock of its own; `CacheStore` holds the monitor of the segment around each call. That keeps every rule about locks in one class.

## The node
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--the-node.dark.svg">
  <img alt="The node diagram" src="diagrams/class-diagrams--the-node.light.svg">
</picture>
`Membership` opens no socket and reads no clock. That is why a test can play 120 histories of failures in seconds of real time.

## The library in the application
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--the-library-in-the-application.dark.svg">
  <img alt="The library in the application diagram" src="diagrams/class-diagrams--the-library-in-the-application.light.svg">
</picture>
