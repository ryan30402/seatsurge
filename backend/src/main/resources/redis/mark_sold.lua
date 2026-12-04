-- Replace hold markers with long-lived SOLD markers once payment is confirmed, so a
-- sold-out event keeps being rejected in Redis and never reaches the database.
--
-- KEYS    seat keys
-- ARGV[1] TTL in seconds (kept finite so finished events eventually free memory)
for i = 1, #KEYS do
  redis.call('SET', KEYS[i], 'SOLD', 'EX', ARGV[1])
end
return #KEYS
