-- 只统计真正开始投递的订单。未遍历到的同批订单不计入重试次数。
local state = redis.call('HGET', KEYS[1], 'status')
if not state then return -1 end
if state ~= 'PENDING' then
    redis.call('ZREM', KEYS[2], ARGV[1])
    return -2
end
local n = tonumber(redis.call('HGET', KEYS[1], 'attempts') or '0')
if n >= 5 then return 0 end
local now = tonumber(redis.call('TIME')[1])
redis.call('HSET', KEYS[1], 'lastAttempt', now, 'attempts', n+1)
redis.call('ZADD', KEYS[3], 'NX', now+90, ARGV[1])
return n+1
