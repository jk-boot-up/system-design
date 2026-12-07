# 09 API catalogue (`/api/v1`)
Errors are RFC 9457 problem JSON with a `code`.
| Method and path | Auth | Result |
|---|---|---|
| `POST /dev/token` `{userId}` | none, only when `video.dev-tokens=true` | `{token}` (404 otherwise) |
| `POST /videos` `{title}` | bearer | 201 video (UPLOADING); 400 `INVALID_TITLE` |
| `PUT /videos/{id}/source` raw body, `Content-Type: video/*` | owner | 202 video (QUEUED); 403 `NOT_YOUR_VIDEO`, 409 `ALREADY_UPLOADED`, 413 `TOO_LARGE`, 415, 400 `EMPTY_UPLOAD` |
| `GET /videos/{id}` | none | status, size, resolution, duration, renditions, `playbackUrl`, `posterUrl` (when READY), `error` |
| `GET /videos` | bearer | caller's last 50 videos |
| `DELETE /videos/{id}` | owner | 204; removes source and renditions |
| `GET /play/{id}/master.m3u8` · `/play/{id}/poster.jpg` · `/play/{id}/{rendition}/index.m3u8` · `/play/{id}/{rendition}/seg_N.ts` | none | only READY; segments `Cache-Control: public, max-age=31536000, immutable`; playlists 5 min |
