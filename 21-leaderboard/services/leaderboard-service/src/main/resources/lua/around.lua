-- How many of this shard stand ahead of a point, and who is right above and below it.
-- KEYS: warm marker, board.   ARGV: sort key, player, radius.   The player usually lives in another shard; only the position matters.
if redis.call('EXISTS', KEYS[1]) == 0 then return {'-1'} end
local ahead = redis.call('ZCOUNT', KEYS[2], '(' .. ARGV[1], '+inf')
-- Players with exactly the same key are ordered by id, larger first. Find my place among them by halving, not by reading them all:
-- on a board where thousands share a score this is the difference between 12 steps and thousands.
local behind = ahead + redis.call('ZCOUNT', KEYS[2], ARGV[1], ARGV[1])
while ahead < behind do
  local middle = math.floor((ahead + behind) / 2)
  if redis.call('ZREVRANGE', KEYS[2], middle, middle)[1] > ARGV[2] then ahead = middle + 1 else behind = middle end
end
local radius = tonumber(ARGV[3])
local out = { '0', tostring(ahead), '0' }
if radius > 0 then
  local above = {}
  if ahead > 0 then above = redis.call('ZREVRANGE', KEYS[2], math.max(0, ahead - radius), ahead - 1, 'WITHSCORES') end
  out[3] = tostring(#above / 2)
  for _, v in ipairs(above) do out[#out + 1] = v end
  -- one more than asked for: the player at the point may be in this shard, and the caller drops them
  for _, v in ipairs(redis.call('ZREVRANGE', KEYS[2], ahead, ahead + radius, 'WITHSCORES')) do out[#out + 1] = v end
end
return out
