# Classes

## The indexes (package `geo`, plain Java)

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--the-indexes-package-geo-plain-java.dark.svg">
  <img alt="The indexes (package `geo`, plain Java) diagram" src="diagrams/class-diagrams--the-indexes-package-geo-plain-java.light.svg">
</picture>

An index only decides *which points to offer*. The exact distance check, the filter by category, the limit and the order are in `Collector`, once for all four. A mistake in an index can therefore only lose points or
check too many, and the comparison with `ScanIndex` finds the lost ones.

`SortedPoints` is shared by the geohash and the cell index on purpose: what differs in the measurements is the shape of the cells and not the quality of two containers.

## Following the table

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--following-the-table.dark.svg">
  <img alt="Following the table diagram" src="diagrams/class-diagrams--following-the-table.light.svg">
</picture>

## Friends

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--friends.dark.svg">
  <img alt="Friends diagram" src="diagrams/class-diagrams--friends.light.svg">
</picture>

Everything in `friends.core` is plain Java without threads of its own, clock or network: time comes in as a parameter. This is why the hard rules (order, borders, skipping) are tested in milliseconds.
