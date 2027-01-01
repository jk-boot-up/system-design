-- Many players on one board, for filling an empty shard. KEYS: banned set, board.   ARGV: expiry, then pairs of sort key and player.
-- Same rules as apply.lua, so live scores may arrive in the middle of a rebuild and a ban made during it is respected.
for i = 2, #ARGV, 2 do
  if redis.call('SISMEMBER', KEYS[1], ARGV[i + 1]) == 0 then redis.call('ZADD', KEYS[2], 'GT', ARGV[i], ARGV[i + 1]) end
end
redis.call('EXPIREAT', KEYS[2], ARGV[1], 'NX')
return { '1' }
