-- Join the waiting room for an event (idempotent: joining twice keeps your place).
--
-- KEYS[1] queue sorted set          queue:{<eventId>}
-- KEYS[2] sequence counter          queue:{<eventId>}:seq
-- KEYS[3] this user's admission key queue:{<eventId>}:admit:<userId>
-- ARGV[1] user id
--
-- Returns {admitted (0|1), position in line (1-based, 0 if admitted), admission seconds left}.
-- Position comes from a server-side counter rather than a timestamp, so two users
-- arriving in the same millisecond still get a strict order.
if redis.call('EXISTS', KEYS[3]) == 1 then
  return { 1, 0, redis.call('TTL', KEYS[3]) }
end
local rank = redis.call('ZRANK', KEYS[1], ARGV[1])
if not rank then
  local seq = redis.call('INCR', KEYS[2])
  redis.call('ZADD', KEYS[1], seq, ARGV[1])
  rank = redis.call('ZRANK', KEYS[1], ARGV[1])
end
return { 0, rank + 1, 0 }
