-- A season with a million players, a week with 300,000 and a day with 100,000, written past the service. The same seed gives the same boards.
-- Scores are squeezed towards the low end, as in real games. sort_key = score * 2^22 + (2^22 - 1 - seconds since the board opened), see RankKey.
SELECT setseed(0.42);
INSERT INTO board (id, kind, starts_at, ends_at)
SELECT 'daily-' || to_char(d, 'YYYY-MM-DD'), 'DAILY', d AT TIME ZONE 'UTC', (d + interval '1 day') AT TIME ZONE 'UTC' FROM date_trunc('day', now() AT TIME ZONE 'UTC') d
ON CONFLICT DO NOTHING;
INSERT INTO board (id, kind, starts_at, ends_at)
SELECT 'weekly-' || to_char(d, 'IYYY"-W"IW'), 'WEEKLY', d AT TIME ZONE 'UTC', (d + interval '7 days') AT TIME ZONE 'UTC' FROM date_trunc('week', now() AT TIME ZONE 'UTC') d
ON CONFLICT DO NOTHING;
INSERT INTO board (id, kind, starts_at, ends_at)
SELECT 'season-' || n, 'SEASON', (timestamp '2026-01-05' + n * interval '28 days') AT TIME ZONE 'UTC', (timestamp '2026-01-05' + (n + 1) * interval '28 days') AT TIME ZONE 'UTC'
FROM (SELECT floor(extract(epoch FROM (now() AT TIME ZONE 'UTC') - timestamp '2026-01-05') / 86400 / 28)::int AS n) s
ON CONFLICT DO NOTHING;
INSERT INTO board_best (board_id, player_id, sort_key)
SELECT b.id, 'player-' || i, (1 + floor(power(random(), 3) * 100000))::bigint * 4194304 + (4194303 - floor(random() * extract(epoch FROM now() - b.starts_at))::bigint)
FROM board b JOIN (VALUES ('DAILY', 100000), ('WEEKLY', 300000), ('SEASON', 1000000)) AS size (kind, n) USING (kind)
CROSS JOIN LATERAL generate_series(1, size.n) AS i
WHERE now() >= b.starts_at AND now() < b.ends_at
ON CONFLICT DO NOTHING;
ANALYZE board_best;
VACUUM board_best;
