# 11 System, module and service diagrams

The system as built: names are the names in the code (`services/*`) and in `deploy/compose/compose.yaml`.

## 11.1 System diagram

Solid arrows are synchronous calls, dotted arrows are Kafka. Host ports of the compose stack are in brackets.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--system-diagram.dark.svg">
  <img alt="System diagram diagram" src="diagrams/system-module-service-diagrams--system-diagram.light.svg">
</picture>

## 11.2 Service interaction map

| Service | Calls | Publishes | Consumes |
|---|---|---|---|
| url-service | PostgreSQL (write), Redis (invalidate) | none | none |
| redirect-service | Redis, PostgreSQL (read) | `url-shortener.clicks` | none |
| click-analytics | PostgreSQL (`clicks_daily`) | none | `url-shortener.clicks` |

No service calls another service over HTTP. Writers and readers meet only in the database, the cache and the topic, so the read path keeps working while url-service is down.

## 11.3 Module diagram: inside each service

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--module-diagram-inside-each-service.dark.svg">
  <img alt="Module diagram: inside each service diagram" src="diagrams/system-module-service-diagrams--module-diagram-inside-each-service.light.svg">
</picture>

`resolve` never writes; `clicks` is called after the response is sent, so a slow Kafka cannot slow a redirect.

## 11.4 Key flow: a redirect that misses every cache

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--key-flow-a-redirect-that-misses-every-cache.dark.svg">
  <img alt="Key flow: a redirect that misses every cache diagram" src="diagrams/system-module-service-diagrams--key-flow-a-redirect-that-misses-every-cache.light.svg">
</picture>
