-- Admit the next batch of users from the waiting room.
--
-- KEYS[1] queue sorted set   queue:{<eventId>}
-- ARGV[1] how many to admit
-- ARGV[2] admission TTL in seconds (how long an admitted user may shop)
-- ARGV[3] admission key prefix queue:{<eventId>}:admit:
--
-- Returns {number admitted, number still waiting}.
-- Popping and granting happen in one script, so a crash can never drop someone
-- from the line without admitting them. The admission keys share the queue's hash
-- tag, which keeps them in the same cluster slot as KEYS[1].
local popped = redis.call('ZPOPMIN', KEYS[1], ARGV[1])
local admitted = 0
for i = 1, #popped, 2 do
  redis.call('SET', ARGV[3] .. popped[i], '1', 'EX', ARGV[2])
  admitted = admitted + 1
end
return { admitted, redis.call('ZCARD', KEYS[1]) }
