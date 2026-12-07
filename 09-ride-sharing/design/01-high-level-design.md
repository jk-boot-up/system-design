# 01 High-level design
One stateless service. PostgreSQL = trips and offers (truth); Redis = driver positions (ephemeral, rebuilt by the next heartbeat in seconds, so it needs no persistence). Shard Redis by geohash prefix to scale writes; shard trips by city. Drivers poll `GET /drivers/me/offer` (v1); production pushes over a WebSocket (see the chat project).
