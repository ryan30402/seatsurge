-- Release seat keys, but only the ones still owned by the caller (compare-and-delete).
-- Without the ownership check a slow request could delete a hold that expired and
-- was since taken by somebody else.
--
-- KEYS    seat keys
-- ARGV[1] owner token (the order id)
-- Returns the number of keys deleted.
local released = 0
for i = 1, #KEYS do
  if redis.call('GET', KEYS[i]) == ARGV[1] then
    redis.call('DEL', KEYS[i])
    released = released + 1
  end
end
return released
