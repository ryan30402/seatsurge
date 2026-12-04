-- Atomically reserve a set of seats for one owner: all of them or none.
--
-- KEYS    seat keys, e.g. seat:{<eventId>}:<seatId>  (the {..} hash tag keeps one
--         event's seats in a single Redis Cluster slot so the script stays legal)
-- ARGV[1] owner token (the order id)
-- ARGV[2] hold TTL in seconds
--
-- Returns 0 on success, or the 1-based index of the first seat that was taken.
-- Redis runs a script single-threaded, so no other client can interleave between
-- the check loop and the write loop.
for i = 1, #KEYS do
  if redis.call('EXISTS', KEYS[i]) == 1 then
    return i
  end
end
for i = 1, #KEYS do
  redis.call('SET', KEYS[i], ARGV[1], 'EX', ARGV[2])
end
return 0
