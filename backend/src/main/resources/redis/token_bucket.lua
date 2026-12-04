-- Token-bucket rate limiter. Bursts up to `capacity`, refills continuously.
--
-- KEYS[1] bucket key
-- ARGV[1] capacity (max tokens)
-- ARGV[2] refill rate, tokens per second
-- ARGV[3] tokens requested
--
-- Returns {allowed (0|1), tokens left, retry-after in ms}.
-- Uses the Redis server clock so app instances with skewed clocks agree.
local capacity = tonumber(ARGV[1])
local refill_per_sec = tonumber(ARGV[2])
local requested = tonumber(ARGV[3])

local t = redis.call('TIME')
local now_ms = t[1] * 1000 + math.floor(t[2] / 1000)

local state = redis.call('HMGET', KEYS[1], 'tokens', 'ts')
local tokens = tonumber(state[1])
local ts = tonumber(state[2])
if tokens == nil or ts == nil then
  tokens = capacity
  ts = now_ms
end

local elapsed_ms = math.max(0, now_ms - ts)
tokens = math.min(capacity, tokens + elapsed_ms * refill_per_sec / 1000)

local allowed = 0
local retry_after_ms = 0
if tokens >= requested then
  tokens = tokens - requested
  allowed = 1
else
  retry_after_ms = math.ceil((requested - tokens) * 1000 / refill_per_sec)
end

redis.call('HSET', KEYS[1], 'tokens', tostring(tokens), 'ts', now_ms)
-- An idle bucket is indistinguishable from a full one, so let it expire.
redis.call('PEXPIRE', KEYS[1], math.ceil(capacity / refill_per_sec * 1000) + 1000)

return { allowed, math.floor(tokens), retry_after_ms }
