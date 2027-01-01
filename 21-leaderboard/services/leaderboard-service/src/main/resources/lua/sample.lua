-- The keys at places 0, 1, 2 ... and then at places growing by a factor (1 + epsilon). See RankSummary for why.
-- KEYS: warm marker, board.   ARGV: epsilon.   Answers size, then pairs of place and sort key.
if redis.call('EXISTS', KEYS[1]) == 0 then return {'-1'} end
local size = redis.call('ZCARD', KEYS[2])
local out = { '0', tostring(size) }
local function keep(place)
  local entry = redis.call('ZREVRANGE', KEYS[2], place, place, 'WITHSCORES')
  out[#out + 1] = tostring(place)
  out[#out + 1] = entry[2]
end
local place, last = 0, -1
while place < size do
  keep(place)
  last = place
  place = math.max(place + 1, math.floor(place * (1 + tonumber(ARGV[1]))))
end
if size > 0 and last ~= size - 1 then keep(size - 1) end
return out
