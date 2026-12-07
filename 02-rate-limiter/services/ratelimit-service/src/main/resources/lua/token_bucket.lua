-- KEYS[1] state hash. ARGV: limit, period_ms, burst, cost, [now_ms: tests only; production uses Redis TIME]
-- Returns {allowed(1|0), remaining, retry_after_ms, reset_after_ms}
--
-- Exact integer arithmetic: tokens are stored multiplied by period_ms ("scaled"). One millisecond adds `limit` scaled units, so
-- no floating-point rounding can make this script and the in-memory reference disagree.
local limit  = tonumber(ARGV[1])
local period = tonumber(ARGV[2])
local burst  = tonumber(ARGV[3])
local cost   = tonumber(ARGV[4])
local now
if ARGV[5] and ARGV[5] ~= '' then
  now = tonumber(ARGV[5])
else
  local t = redis.call('TIME')
  now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
end

local capacity = burst * period
local h = redis.call('HMGET', KEYS[1], 's', 'ts')
local scaled
if h[1] == false or h[2] == false then
  scaled = capacity                                -- a new key starts with a full bucket
else
  local elapsed = math.max(0, now - tonumber(h[2]))   -- a backwards clock never destroys tokens
  elapsed = math.min(elapsed, math.ceil(capacity / limit))   -- more than a full refill adds nothing; keeps numbers small
  scaled = math.min(capacity, tonumber(h[1]) + elapsed * limit)
end

local need = cost * period
local allowed = 0
local retry = 0
if scaled >= need then
  scaled = scaled - need
  allowed = 1
else
  retry = math.ceil((need - scaled) / limit)
end
local reset = math.ceil((capacity - scaled) / limit)

redis.call('HSET', KEYS[1], 's', string.format('%d', scaled), 'ts', string.format('%d', now))
redis.call('PEXPIRE', KEYS[1], reset + 1000)       -- state is only needed until the bucket would be full again
return {allowed, math.floor(scaled / period), retry, reset}
