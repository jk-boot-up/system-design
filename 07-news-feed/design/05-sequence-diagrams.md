# 05 Sequence diagrams
**Post by a normal author**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--sequence-diagrams.dark.svg">
  <img alt="Sequence diagrams diagram" src="diagrams/sequence-diagrams--sequence-diagrams.light.svg">
</picture>
**Read with a cold timeline (Redis lost or inactive user)**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--sequence-diagrams-2.dark.svg">
  <img alt="Sequence diagrams diagram" src="diagrams/sequence-diagrams--sequence-diagrams-2.light.svg">
</picture>
**Follow**: one transaction inserts the edge and updates both counters; then the followee's recent posts are added to the follower's built timeline (immediate effect, F4). **Unfollow** removes the followee's ids from the timeline.
