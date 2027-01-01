-- Declares a shard filled, but only if it is still the process that the filling began with.
-- KEYS: warm marker, loading marker.   ARGV: the token of this filling.
-- A Redis that restarted half way has lost the loading marker together with the rows, so this refuses and the filling starts again.
if redis.call('GET', KEYS[2]) ~= ARGV[1] then return { '0' } end
redis.call('SET', KEYS[1], '1')
redis.call('DEL', KEYS[2])
return { '1' }
