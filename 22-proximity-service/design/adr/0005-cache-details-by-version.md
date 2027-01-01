# 0005: Cache the details of a place by id and version, not the searches

Status: accepted

## Context

A search finds 20 ids in the memory of the node. Names and categories are not there. Reading 20 rows for each of 17,400 searches a second would be 348,000 rows a second from the database. What should be cached, and under
which key?

The usual idea, "cache the answer of the search", needs a key that two people share. Measured with 100,000 searches within 2 km by people spread over the dense city (`./gradlew bench`):

| Key of a search | Different keys | Hit rate | Area to fetch, compared with the circle |
|---|---:|---:|---:|
| Exact position | 100,000 | 0.0 % | 1.00 |
| Rounded to 4 decimals, 11 m | 97,345 | 2.7 % | 1.01 |
| Cell of level 16, 139 m | 17,048 | 83.0 % | 1.20 |
| Cell of level 14, 558 m | 1,853 | 98.1 % | 1.92 |
| Cell of level 12, 2.2 km | 165 | 99.8 % | 6.49 |

An entry that stands for a whole cell must hold the answer for the circle grown by the diagonal of the cell, and each person's own circle is cut out of it afterwards.

## Options

| Option | What it costs |
|---|---|
| Cache answers by position | Useless, as measured |
| Cache answers by cell | 83 % at best with little overhead, for *each* radius and category apart. A changed place makes all cells around it wrong, and somebody must find and delete them. Positions of people become keys in a shared store |
| Cache details under `place:{id}` | Few keys, but a change must delete the entry, and a slow reader may put the old row back just after the deletion |
| **Cache details under `place:{id}:v{version}`** | Old versions take space until they expire |

## Decision

Details are cached under id and version. The index knows the version of each place, so a node asks for exactly what it expects. An entry is right for ever; nothing is ever deleted from the cache.
`PlacesIT.aCacheEntryOfAnOldVersionIsNeverShown` shows the old entry still there and nobody reading it.

A row that was read is stored under *its own* version, which may be newer than the one the node asked for, when the change has not reached its index yet.

## Consequences

- Searches are not cached. They are the cheap part: 47 distances in the city.
- No position of a person is ever part of a key.
- The cache holds places and not combinations: 200,000 entries cover every possible search.
- Redis is not needed for an answer. It may be slow for 100 ms; then the database answers, and after three failures in a row Redis is left alone for a second (`PlacesIT.withoutRedisSearchesGoOnAndOnlyAFewWait`). In the first version one failure was enough. Then a pause of 100 ms anywhere sent the whole load of a second to the database, and the load test fell to 126 searches a second.
- Names are written to Redis without waiting, over the connection that all searches share. A pipeline of Spring opens a new connection each time; under load Redis could not be reached any more.

## When to choose differently

If the search itself is the expensive part (PostGIS, text and ranking, an outside service), cache by cell: level 16 gives 83 % and 20 % more to fetch. With fewer than some million places, keep the names in the index and drop
Redis altogether: 200,000 × 60 bytes are 12 MB.
