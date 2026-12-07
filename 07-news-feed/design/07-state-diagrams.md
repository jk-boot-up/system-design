# 07 State diagrams
**A user's cached timeline**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--state-diagrams.dark.svg">
  <img alt="State diagrams diagram" src="diagrams/state-diagrams--state-diagrams.light.svg">
</picture>
Fan-out skips NotBuilt users (an inactive user costs nothing, N4).
**A post**: `Live` → `Deleted` (flag set; hydration skips it; timelines are never edited, entries just resolve to nothing).
**An author**: `Normal` ↔ `Celebrity` as the follower count crosses 10 000. Nothing migrates: ids already pushed stay in timelines; later posts are pulled; merge de-duplicates by id.
