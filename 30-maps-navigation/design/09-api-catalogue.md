# Interface

Errors are RFC 9457 problem details with a stable `code`. A 503 carries `Retry-After`. Coordinates are latitude, then longitude.

## Navigation role (ports 22081 and 22082)

| Call | Answer |
|---|---|
| `GET /api/v1/routes?from=lat,lon&to=lat,lon` | The fastest route now |
| … `&alternatives=0..3` | Up to three more |
| … `&departAt=2026-01-05T08:00:00Z` | More than 30 minutes ahead: usual speeds of that hour |
| … `&roads=true` | Also the ids of the roads |
| `GET /api/v1/routes/compare?from&to` | Five search methods on free roads |
| `GET /api/v1/places?q=stat` | Up to eight places and streets |
| `POST /api/v1/match` | Puts up to 500 positions on roads |
| `GET /api/v1/map` | Name, edition, bounds, landmarks, bridges |
| `GET /api/v1/traffic` | Age and size of the live traffic, speed on each bridge |
| `GET /tiles/{edition}/{z}/{x}/{y}.mvt` | Base tile, may be cached for ever |
| `GET /traffic/{z}/{x}/{y}.mvt` | Traffic tile, five seconds |

A route, shortened:

```json
{
  "from": {"lat": 12.01, "lon": -38.03}, "to": {"lat": 11.94, "lon": -37.93},
  "departure": "2026-01-05T08:00:00Z",
  "routes": [{
    "seconds": 1043, "earliestSeconds": 959, "latestSeconds": 1137, "metres": 12870, "arrival": "2026-01-05T08:17:23Z",
    "line": [[12.01, -38.03], [12.0101, -38.0291]],
    "steps": [{"text": "Head east on Corby Road", "road": "Corby Road", "metres": 410, "lat": 12.01, "lon": -38.03}],
    "via": ["Belton Motorway", "Marley Avenue"]
  }],
  "traffic": {"state": "live", "ageSeconds": 4.1, "weights": 57},
  "junctionsLookedAt": 700, "searchMicros": 310.5
}
```

| Code | Status | Meaning |
|---|---|---|
| `bad-point` | 400 | Not `latitude,longitude` |
| `no-road-near` | 422 | No open road within 1 km |
| `no-way` | 422 | Closed roads separate the points |
| `busy` | 503 | All places for searches are taken |
| `other-edition` | 404 | The tile belongs to another map |

## Traffic role (port 22083)

| Call | Answer | Repeating it |
|---|---|---|
| `POST /api/v1/positions` | 202 and the number of accepted positions | Harmless: seen positions are dropped |
| `PUT /api/v1/closures/{id}` (operator) | 201, or 200 when it exists | Harmless; 409 when the id means something else |
| `DELETE /api/v1/closures/{id}` (operator) | 204 | Harmless |
| `GET /api/v1/closures` | Active closures | |
| `PUT /api/v1/trips/{id}/arrival` | 204 | Harmless: counted once |
| `GET /api/v1/trips/accuracy` | Error of arrival times in the last hour | |

```json
{"reports": [{"vehicleId": "phone-7f3a9c21", "positions": [{"lat": 12.0031, "lon": -38.0112, "atMillis": 1767600000000}]}]}
```

A request takes up to 500 reports with 120 positions each. Positions older than ten minutes or more than ten seconds ahead are left out, and the count in the answer shows it.

```json
{"bridge": "Marbury Bridge", "reason": "repairs until Friday"}
```

Instead of a bridge, `lat` and `lon` name the nearest road; both directions are closed.

## Fleet role (port 22084, local only)

`GET /sim` shows the simulation. `PUT /sim/jams/{bridge}` with `{"factor": 0.08}` slows a bridge to 8 % of its speed; a factor of 1 ends the jam.
