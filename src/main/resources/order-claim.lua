-- 先延后下次投递时间，再发送。进程退出后租期届满可再次认领。
redis.replicate_commands()
local now = tonumber(redis.call('TIME')[1])
local ids = redis.call('ZRANGEBYSCORE', KEYS[1], '-inf', now, 'LIMIT', 0, 100)
for _, id in ipairs(ids) do
    redis.call('ZADD', KEYS[1], now + 30, id)
end
return ids
