# 09 API catalogue
Bearer token; RFC 9457 errors with `code`.
| Method | Path | Result |
|---|---|---|
| PUT | `/api/v1/drivers/me/location` `{lat, lon, available}` | 204 · 400 `INVALID_COORDINATES` |
| DELETE | `/api/v1/drivers/me/location` | 204 (go offline) |
| GET | `/api/v1/drivers/me/offer` | 200 trip · 204 none |
| POST | `/api/v1/rides` `{pickup{lat,lon}, dropoff{lat,lon}}` | 202 trip (`OFFERED` or `NO_DRIVERS`) · 400 `INVALID_COORDINATES` `TRIP_TOO_LONG` · 409 `ACTIVE_TRIP_EXISTS` |
| GET | `/api/v1/trips/{id}` | participants only: 403 `NOT_YOUR_TRIP` · 404 |
| POST | `/api/v1/trips/{id}/accept` `decline` `start` `complete` | driver; 409 `NOT_OFFERED` `OFFER_EXPIRED` `INVALID_STATE` |
| POST | `/api/v1/trips/{id}/cancel` | rider or driver, before pickup; 409 once in progress |
