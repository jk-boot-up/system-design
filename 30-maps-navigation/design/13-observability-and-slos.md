# Observability

## Promises

| Promise | Measured by | Target over 30 days |
|---|---|---|
| Routes answer | Share of `/api/v1/routes` without 5xx | 99.95 % |
| Routes are fast | `http_server_requests_seconds` for that path | 95 % under 50 ms, 99 % under 150 ms |
| Traffic is fresh | `maps_traffic_age_seconds` | Under 30 s for 99.5 % of the time |
| Arrivals are right | `/api/v1/trips/accuracy` | Mean error under 10 % |

Traffic has a weaker promise than routes on purpose. Its loss makes routes worse, not wrong.

## Metrics

| Metric | What it tells |
|---|---|
| `maps_route_seconds` | Time of a plan inside the node, without HTTP |
| `maps_routes_shed_total` | Requests refused because all searches were busy |
| `maps_customize_seconds` | Cost of a new snapshot |
| `maps_weights_number` | Must rise; if it stands still, the renewing thread is stuck |
| `maps_traffic_age_seconds`, `maps_traffic_roads` | Age of the newest report; how many roads are measured |
| `maps_positions_total{result}` | Accepted positions, and those with a wrong clock |
| `maps_observations_total{stage}` | matched, counted, repeated-or-late |
| `maps_messages_damaged_total{topic}` | Should stay at zero |
| `maps_tiles_built`, `maps_tiles_hits`, `maps_tiles_cached_bytes` | Whether the cache is large enough |

## Alerts

| Alert | Condition | Why this one |
|---|---|---|
| Traffic is late | Age over 120 s for 5 min | Half of the reports' weight is gone after 5 min |
| Matching has stopped | Positions rise, matched observations do not, for 5 min | The city is driving, and we are blind |
| Few roads measured | `maps_traffic_roads` under half of the same hour last week | Finds a quiet loss of one region, which the age does not show |
| Weights stand still | `maps_weights_number` unchanged for 2 min | Even without news it must rise every 30 s |
| Routes are refused | Any shed requests for 5 min | The nodes are too few |

One trap: `maps_traffic_age_seconds` shows the *newest* region. If one region of eight stops, the age stays low. That is why the number of measured roads has its own alert.

## Logs

One line of JSON per event (`LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs`). Normal operation is quiet: the map is ready, a partition is taken over, usual speeds are loaded. No position and no vehicle is
ever logged.

## A question for the dashboard

"Is it us or is it the city?" A slow city shows low speeds with many measured roads. A broken pipeline shows few measured roads. Put both curves in one picture.
