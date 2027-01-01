-- KEYS: banned set, then the boards.   ARGV: player.
-- The name stays in the banned set: a score that was already on its way would otherwise put the player back a millisecond later.
redis.call('SADD', KEYS[1], ARGV[1])
for i = 2, #KEYS do redis.call('ZREM', KEYS[i], ARGV[1]) end
return { '1' }
