#!/usr/bin/env bash
# Journey on the compose stack with the real encoder: generate a 6-second test clip with ffmpeg (inside a throwaway container), upload it
# through node 1, wait for a worker to encode it, then play it through the CDN edge: master playlist, a rendition playlist and a segment;
# the second request for the segment must be a cache HIT. Also checks that a non-video upload fails cleanly.
set -euo pipefail
N1=${VIDEO1:-http://localhost:20081}; CDN=${CDN:-http://localhost:20080}
fail() { echo "FAIL: $*" >&2; exit 1; }
for _ in $(seq 1 90); do curl -sf "$N1/actuator/health/readiness" >/dev/null && break; sleep 2; done
tok() { curl -sf -X POST "$N1/api/v1/dev/token" -H 'Content-Type: application/json' -d "{\"userId\":\"$1\"}" | sed 's/.*"token":"\([^"]*\)".*/\1/'; }
jf() { grep -o "\"$2\":\"[^\"]*\"" <<<"$1" | head -1 | cut -d: -f2- | tr -d \"; }
WORK=$(mktemp -d); WP=$(cygpath -m "$WORK" 2>/dev/null || echo "$WORK"); trap 'rm -rf "$WORK"' EXIT
MSYS_NO_PATHCONV=1 docker run --rm -u 0 -v "$WP:/out" --entrypoint ffmpeg video/video-service:0.1.0 -hide_banner -loglevel error -f lavfi -i testsrc2=size=1280x720:rate=30 \
  -f lavfi -i sine=frequency=440 -t 6 -pix_fmt yuv420p -c:v libx264 -c:a aac /out/clip.mp4 || fail "could not generate a test clip"
T=$(tok owner$RANDOM)
v=$(curl -sf -X POST "$N1/api/v1/videos" -H "Authorization: Bearer $T" -H 'Content-Type: application/json' -d '{"title":"smoke clip"}'); id=$(jf "$v" id)
curl -sf -X PUT "$N1/api/v1/videos/$id/source" -H "Authorization: Bearer $T" -H 'Content-Type: video/mp4' --data-binary @"$WP/clip.mp4" >/dev/null
echo "uploaded $(stat -c %s "$WORK/clip.mp4" 2>/dev/null || wc -c <"$WORK/clip.mp4") bytes; waiting for the encoder"
for _ in $(seq 1 90); do s=$(jf "$(curl -sf "$N1/api/v1/videos/$id")" status); [ "$s" = READY ] && break; [ "$s" = FAILED ] && fail "encoding failed: $(curl -s "$N1/api/v1/videos/$id")"; sleep 2; done
[ "$s" = READY ] || fail "not ready after 3 minutes (status $s)"
info=$(curl -sf "$N1/api/v1/videos/$id"); echo "ready: $(grep -o '"renditions":\[[^]]*\]' <<<"$info")"
master=$(curl -sf "$CDN/api/v1/play/$id/master.m3u8"); grep -q "#EXT-X-STREAM-INF" <<<"$master" || fail "bad master playlist"
grep -q "720p/index.m3u8" <<<"$master" || fail "master has no 720p"; grep -q "1080p" <<<"$master" && fail "1080p must not exist for a 720p source"
pl=$(curl -sf "$CDN/api/v1/play/$id/720p/index.m3u8"); seg=$(grep -m1 '\.ts$' <<<"$pl"); [ -n "$seg" ] || fail "no segments listed"
echo "playlist has $(grep -c '\.ts$' <<<"$pl") segments, first: $seg"
h1=$(curl -sf -D - -o "$WP/seg.bin" "$CDN/api/v1/play/$id/720p/$seg" | tr -d '\r'); h2=$(curl -sf -D - -o "$WP/seg.bin" "$CDN/api/v1/play/$id/720p/$seg" | tr -d '\r')
grep -qi "x-cache: MISS" <<<"$h1" || fail "first segment request should be a MISS: $h1"; grep -qi "x-cache: HIT" <<<"$h2" || fail "second should be a HIT: $h2"
grep -qi "immutable" <<<"$h2" || fail "segments should be immutable"
echo "segment: first request MISS (origin), second HIT (edge)"
echo "not a video" > "$WORK/bad.txt"
b=$(curl -sf -X POST "$N1/api/v1/videos" -H "Authorization: Bearer $T" -H 'Content-Type: application/json' -d '{"title":"bad"}'); bid=$(jf "$b" id)
curl -sf -X PUT "$N1/api/v1/videos/$bid/source" -H "Authorization: Bearer $T" -H 'Content-Type: video/mp4' --data-binary @"$WP/bad.txt" >/dev/null
for _ in $(seq 1 60); do bs=$(jf "$(curl -sf "$N1/api/v1/videos/$bid")" status); [ "$bs" = FAILED ] && break; sleep 2; done
[ "$bs" = FAILED ] || fail "a text file should end FAILED, got $bs"
echo "a non-video upload ended FAILED: $(jf "$(curl -sf "$N1/api/v1/videos/$bid")" error)"
echo "SMOKE OK"
