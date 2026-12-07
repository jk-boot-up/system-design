# Video streaming

Upload a video, encode it into an adaptive-bitrate HLS ladder (240p–1080p, never upscaled), store it as blobs in S3-compatible object storage and
play it through a CDN edge. Metadata and the job queue live in PostgreSQL; any number of stateless nodes both serve the API and run encoder workers.
Java 25, Spring Boot 4.2, PostgreSQL 19, SeaweedFS (S3), ffmpeg, nginx as the edge.

| Read | |
|---|---|
| [Status](STATUS.md) · [Prerequisites](PREREQUISITES.md) | Done/open, tools |
| [Specification](design/SPEC.md) · [Design documents](design/README.md) | Requirements, flows, ADRs |

```
10-video-streaming/
├─ design/
├─ services/video-service/   API, upload, transcode workers, playback origin
├─ deploy/compose            PostgreSQL, SeaweedFS, two video nodes, nginx edge cache (project "video")
├─ deploy/k8s                Deployment, HPA, PDB, network policy, overlays
└─ tests/e2e/smoke.sh        upload → encode → play through the edge (cache MISS then HIT)
```
Ports 20000–20099: edge 20080, nodes 20081 and 20082, PostgreSQL 20032, S3 20033.
