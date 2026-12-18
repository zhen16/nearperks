-- 仅接受已提交的数据库终态。旧订单不得删除用户后来取得的新资格。
local uid, id, state = ARGV[1], ARGV[2], ARGV[3]
if state ~= 'SUCCESS' and state ~= 'FAILED' then return 0 end
if redis.call('HGET', KEYS[3], 'userId') ~= uid or
   redis.call('HGET', KEYS[3], 'voucherId') ~= ARGV[4] then return 0 end
local old = redis.call('HGET', KEYS[3], 'status')
if old == state then return 1 end
if old ~= 'PENDING' or redis.call('HGET', KEYS[2], uid) ~= id then return 0 end
redis.call('ZSCORE', KEYS[4], id)
if state == 'FAILED' then
    if redis.call('EXISTS', KEYS[1]) == 0 then return 0 end
    redis.call('INCR', KEYS[1])
    redis.call('HDEL', KEYS[2], uid)
end
redis.call('HSET', KEYS[3], 'status', state)
redis.call('ZREM', KEYS[4], id)
if KEYS[5] then redis.call('ZREM', KEYS[5], id) end
return 1
