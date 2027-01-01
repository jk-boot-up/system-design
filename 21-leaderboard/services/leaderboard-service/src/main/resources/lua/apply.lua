-- One result of one player, on all boards it counts for. All keys carry the same {shard} tag, so they live on one node and change together.
-- KEYS: banned set, then the boards.   ARGV: player, then one sort key per board, then one expiry (unix seconds) per board.
-- The sort keys stay strings all the way: turning them into Lua numbers and back would print them as 4.5e+15 and lose digits.
if redis.call('SISMEMBER', KEYS[1], ARGV[1]) == 1 then return { '0' } end
local boards = #KEYS - 1
for i = 1, boards do
  -- GT: only ever move up. That makes the write safe to repeat and safe to arrive late.
  redis.call('ZADD', KEYS[i + 1], 'GT', ARGV[i + 1], ARGV[1])
  redis.call('EXPIREAT', KEYS[i + 1], ARGV[i + 1 + boards], 'NX')
end
return { '1' }
