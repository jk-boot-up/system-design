# Runbooks

Local commands use the compose stack. `T='Authorization: Bearer local-development-admin-token'`.

## Answers are partial

1. `curl -s -H "$T" localhost:21700/v1/status | python3 -m json.tool`: which shard has no copy that is reachable?
2. All reachable but slow: look at `p95Ms`. When all leaves are slow, it is load; lower it at the edge or add a copy.
3. A copy that is unreachable: `docker compose -f deploy/compose/compose.yaml logs --tail 50 leaf-0a`, then `… restart leaf-0a`. It returns when it has read what it missed.
4. A copy that is unreachable although its log is quiet, right after a restart: it may have the address of another leaf and refuse with 421. The root looks names up again every five seconds, so this ends by itself.
5. Do not raise the deadline as a first step. It turns answers with holes into slow answers and fills the 64 places of the root.

## A leaf does not become ready

The log line `caught up at change …` is missing.

- `cannot follow the page log`: the database is away and the leaf has no files of its own. Bring the database back.
- No warning, and `lag` in the status falls: it is building its index. Wait.
- `index is damaged and will be built again`: normal after a disk problem. If it happens again on the same machine, replace the disk.

## Build one copy again

When a copy gives other answers than its twin, or its files are suspect:

```bash
docker compose -f deploy/compose/compose.yaml rm -sf leaf-0b
docker volume rm web-search-engine_index-0b
docker compose -f deploy/compose/compose.yaml up -d leaf-0b
```

The other copy answers alone meanwhile. Never do this to both copies of a shard at the same time.

## The database is away

Searching goes on, also after a restart of a leaf, because the leaf has its files. `PUT /v1/pages` answers 503 and the crawler tries again later. New pages and new ranks do not appear. When the database is back, the followers
continue by themselves; the lag shows how far they are.

If the database was restored from a **backup**, its numbers are lower than those the leaves have seen, and they would ignore new changes. Then build every copy again, one of each shard at a time.

## The order of the results became worse over night

1. Did a rank job run? `SELECT * FROM rank_run ORDER BY version DESC LIMIT 5;` compare `pages` and `links` with the run before. Far fewer links: the crawler delivered pages without links.
2. Run it again: `docker compose -f deploy/compose/compose.yaml run --rm builder`. The leaves take the new version within ten seconds.
3. `textScore` and `linkScore` in the answer show which of the two parts changed.

## More shards

The shard of a page is its id modulo the number of shards, so another number moves nearly every page. The builder refuses to start on a log made for another number. The way without interruption:

1. create a second log with the new number and copy the pages into it with `PageLog.put`;
2. start a second set of leaves on it and wait until they are ready;
3. point the roots to the new set, one root after the other;
4. let the crawler write to the new log only; before the switch, write to both.

This needs twice the machines for some hours. To need it rarely, start with several times more shards than machines and let one machine hold several.

## Merging does not keep up

`search_leaf_segments` rises above about 20. The merge thread runs at the lowest priority, so first look at the processor. If changes come faster than one processor can merge, use more shards; a longer refresh interval (`search.leaf.refresh`)
helps at once and costs freshness.
