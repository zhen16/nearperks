package com.nearperks.order;

import com.nearperks.entity.SeckillVoucher;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.ZoneId;
import java.util.*;

@Component
public class OrderRedis {
    static final String AUDIT = "np:seckill:audit";
    private static final String DUE = "np:seckill:due";
    private static final String RECORD = "np:seckill:reservation:";
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final DefaultRedisScript<String> RESERVE = script("seckill.lua", String.class);
    private static final DefaultRedisScript<Long> FINISH = script("order-finish.lua", Long.class);
    private static final DefaultRedisScript<List> CLAIM = script("order-claim.lua", List.class);
    private final StringRedisTemplate redis;

    @javax.annotation.Resource
    private OrderJournal journal;

    void event(String id, OrderJournal.Event type, String extra) {
        journal.record(id, type, null, extra);
    }

    private static final DefaultRedisScript<Long> ATTEMPT = script("order-attempt.lua", Long.class);
    boolean skipSend(String id) {
        Long n = redis.execute(ATTEMPT, Arrays.asList(RECORD + id, DUE, AUDIT), id);
        if (n == null) throw new IllegalStateException("投递计数失败");
        return n <= 0;
    }

    public OrderRedis(StringRedisTemplate redis) {
        this.redis = redis;
    }

    private static <T> DefaultRedisScript<T> script(String file, Class<T> type) {
        DefaultRedisScript<T> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource(file));
        script.setResultType(type);
        return script;
    }

    private List<String> keys(long voucher, long id) {
        return Arrays.asList("np:seckill:stock:" + voucher, "np:seckill:buyers:" + voucher, RECORD + id, DUE, AUDIT);
    }

    public String reserve(SeckillVoucher voucher, long user, long id) {
        long vid = voucher.getVoucherId();
        String result = redis.execute(RESERVE, keys(vid, id), String.valueOf(user), String.valueOf(id),
                String.valueOf(vid), String.valueOf(voucher.getBeginTime().atZone(ZONE).toEpochSecond()),
                String.valueOf(voucher.getEndTime().atZone(ZONE).toEpochSecond()));
        if (String.valueOf(id).equals(result)) {
            journal.record(result, OrderJournal.Event.RESERVED, user, "");
        }
        return result;
    }

    public Reservation find(long id) {
        Map<Object, Object> fields = redis.opsForHash().entries(RECORD + id);
        if (fields.isEmpty()) return null;
        return new Reservation(id, Long.parseLong((String) fields.get("userId")),
                Long.parseLong((String) fields.get("voucherId")), (String) fields.get("status"));
    }

    @SuppressWarnings("unchecked")
    List<String> claim() {
        return redis.execute(CLAIM, Collections.singletonList(DUE));
    }

    void finish(Reservation r, String status) {
        Long done = redis.execute(FINISH, keys(r.getVoucherId(), r.getOrderId()),
                String.valueOf(r.getUserId()), String.valueOf(r.getOrderId()), status,
                String.valueOf(r.getVoucherId()));
        if (!Long.valueOf(1).equals(done)) {
            throw new IllegalStateException("预扣记录或库存异常，需核对订单 " + r.getOrderId());
        }
    }
}
