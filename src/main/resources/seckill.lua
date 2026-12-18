-- KEYS: 库存、每券购买人、预扣记录、待投递集合。订单号始终按字符串处理。
redis.replicate_commands()
local uid, id = ARGV[1], ARGV[2]
local previous = redis.call('HGET', KEYS[2], uid)
if previous then return previous end
local now = tonumber(redis.call('TIME')[1])
if now < tonumber(ARGV[4]) then return 'EARLY' end
if now >= tonumber(ARGV[5]) then return 'ENDED' end
local stock = redis.call('GET', KEYS[1])
if not stock or not string.match(stock, '^%d+$') then return 'UNAVAILABLE' end
if tonumber(stock) <= 0 then return 'EMPTY' end
if redis.call('EXISTS', KEYS[3]) == 1 then return 'CONFLICT' end
-- 先检查队列类型，避免错误键类型导致预扣后写入失败。
redis.call('ZSCORE', KEYS[4], id)
redis.call('ZSCORE', KEYS[5], id)
redis.call('DECR', KEYS[1])
redis.call('HSET', KEYS[2], uid, id)
redis.call('HMSET', KEYS[3], 'userId', uid, 'voucherId', ARGV[3], 'status', 'PENDING', 'attempts', 0, 'reservedAt', now)
redis.call('ZADD', KEYS[4], now, id)
redis.call('ZADD', KEYS[5], now+90, id)
return id
