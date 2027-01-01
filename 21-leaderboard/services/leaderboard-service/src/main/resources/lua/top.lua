-- KEYS: warm marker, board.   ARGV: how many.   Answers {-1} when the shard has not been filled since it started.
if redis.call('EXISTS', KEYS[1]) == 0 then return {'-1'} end
local out = redis.call('ZREVRANGE', KEYS[2], 0, ARGV[1] - 1, 'WITHSCORES')
table.insert(out, 1, '0')
return out
