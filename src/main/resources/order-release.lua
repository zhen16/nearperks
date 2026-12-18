-- 已提交的取消或超时订单。只回补库存，保留原订单号及一人一单资格记录。
local uid, id, voucher = ARGV[1], ARGV[2], ARGV[3]
if redis.call('HGET', KEYS[3], 'userId') ~= uid or
   redis.call('HGET', KEYS[3], 'voucherId') ~= voucher or
   redis.call('HGET', KEYS[3], 'status') ~= 'SUCCESS' then return 0 end
if redis.call('HGET', KEYS[3], 'stockReturned') == '1' then return 1 end
if redis.call('HGET', KEYS[2], uid) ~= id then return 0 end
local stock = redis.call('GET', KEYS[1])
if not stock or not string.match(stock, '^%d+$') then return 0 end
redis.call('INCR', KEYS[1])
redis.call('HSET', KEYS[3], 'stockReturned', '1')
return 1
