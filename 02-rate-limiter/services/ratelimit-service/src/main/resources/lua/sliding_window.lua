-- KEYS[1] state hash. ARGV: limit, period_ms, cost, [now_ms: tests only; production uses Redis TIME]
-- Returns {allowed(1|0), remaining, retry_after_ms, reset_after_ms}
local limit  = tonumber(ARGV[1])
local window = tonumber(ARGV[2])
local cost   = tonumber(ARGV[3])
local now
if ARGV[4] and ARGV[4] ~= '' then
  now = tonumber(ARGV[4])
else
  local t = redis.call('TIME')
  now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
end

local idx = math.floor(now / window)
local h = redis.call('HMGET', KEYS[1], 'w', 'c', 'p')
local current, previous = 0, 0
if h[1] ~= false then
  local w = tonumber(h[1])
  if w == idx then
    current = tonumber(h[2]); previous = tonumber(h[3])
  elseif w == idx - 1 then
    previous = tonumber(h[2])
  end
end

local into = now % window
local estimate = previous * (1 - into / window) + current
local allowed = 0
if estimate + cost <= limit then
  current = current + cost
  allowed = 1
  estimate = estimate + cost
end
local remaining = math.max(0, math.floor(limit - estimate))
local untilNext = window - into

redis.call('HSET', KEYS[1], 'w', idx, 'c', current, 'p', previous)
redis.call('PEXPIRE', KEYS[1], 2 * window)
return {allowed, remaining, allowed == 1 and 0 or untilNext, untilNext}
