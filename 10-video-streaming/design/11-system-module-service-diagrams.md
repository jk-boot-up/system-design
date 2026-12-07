# 11 System, module and service diagrams

Names are the names in the code (`services/video-service`) and in `deploy/compose/compose.yaml`.

## 11.1 System diagram

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--system-diagram.dark.svg">
  <img alt="System diagram diagram" src="diagrams/system-module-service-diagrams--system-diagram.light.svg">
</picture>

Each node is an API, a playback origin and an encoding worker. The `videos` table is the queue ([ADR 0001](adr/0001-postgres-job-queue.md)); renditions are HLS segments in object storage ([ADR 0002](adr/0002-hls-segments-on-object-storage.md)).

## 11.2 Module diagram

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--module-diagram.dark.svg">
  <img alt="Module diagram diagram" src="diagrams/system-module-service-diagrams--module-diagram.light.svg">
</picture>

## 11.3 Video states

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--video-states.dark.svg">
  <img alt="Video states diagram" src="diagrams/system-module-service-diagrams--video-states.light.svg">
</picture>

The master playlist is written after every rendition, so a video in `READY` always plays ([ADR 0004](adr/0004-master-playlist-last.md)).
