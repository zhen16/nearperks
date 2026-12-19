package com.nearperks.order;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import javax.annotation.PreDestroy;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

/** Best-effort telemetry. Never wait for Redis on the Kafka I/O or checkout threads. */
@Component
@Slf4j
public class OrderJournal {
    enum Event {
        RESERVED("库存已预扣，订单已登记"),
        KAFKA_ACK("Kafka 已确认接收消息"),
        DELIVERY_ERROR("消息发送异常，等待重投"),
        CONSUMED("订单消费者已收到消息"),
        DB_COMMITTED("MySQL 订单事务已提交"),
        FINALIZED("Redis 订单状态已确认"),
        RECONCILED("对账完成"),
        REPLAY("已识别终态订单，跳过重复消费"),
        PAID("模拟支付已完成"),
        CANCELLED("用户已主动取消订单"),
        CLOSED("超时未支付，系统自动关单"),
        STOCK_RETURNED("MySQL 与 Redis 库存已回补");

        final String label;
        Event(String label) { this.label = label; }
    }

    static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
            .withZone(ZoneId.of("Asia/Shanghai"));
    private static final String EVENTS = "np:journal:events:";
    private static final String INDEX = "np:journal:recent:";
    private static final DefaultRedisScript<Long> APPEND = new DefaultRedisScript<>(
            "redis.call('RPUSH',KEYS[1],ARGV[1]); redis.call('LTRIM',KEYS[1],-32,-1); " +
            "redis.call('EXPIRE',KEYS[1],604800); " +
            "if KEYS[2] then redis.call('ZADD',KEYS[2],ARGV[2],ARGV[3]); " +
            "redis.call('ZREMRANGEBYRANK',KEYS[2],0,-51); redis.call('EXPIRE',KEYS[2],604800) end; return 1",
            Long.class);

    private final ThreadPoolExecutor writer = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(2048), task -> {
                Thread t = new Thread(task, "order-journal");
                t.setDaemon(true);
                return t;
            }, new ThreadPoolExecutor.DiscardPolicy());
    private final StringRedisTemplate redis;

    public OrderJournal(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @PreDestroy
    public void close() { writer.shutdown(); }

    void record(String id, Event type, Long user, String extra) {
        long time = System.currentTimeMillis();
        String entry = time + "|" + type.name() + "|" + extra;
        writer.execute(() -> {
            try {
                List<String> keys = new ArrayList<>();
                keys.add(EVENTS + id);
                if (user != null) keys.add(INDEX + user);
                redis.execute(APPEND, keys, entry, Long.toString(time), id);
            } catch (RuntimeException ex) {
                log.debug("订单 {} 观察记录写入失败", id, ex);
            }
        });
    }

    Set<String> recent(long user) {
        Set<String> ids = redis.opsForZSet().reverseRange(INDEX + user, 0, 49);
        return ids == null ? Collections.emptySet() : ids;
    }

    static Map<String,String> decode(String entry) {
        String[] fields = entry.split("[|]", 3);
        Event event = Event.valueOf(fields[1]);
        Map<String,String> result = new LinkedHashMap<>();
        result.put("type", event.name());
        result.put("label", event.label + fields[2]);
        result.put("time", FORMAT.format(Instant.ofEpochMilli(Long.parseLong(fields[0]))));
        return result;
    }

    List<Map<String,String>> events(String id) {
        List<Map<String,String>> records = new ArrayList<>();
        List<String> raw = redis.opsForList().range(EVENTS + id, -32, -1);
        if (raw != null) {
            for (String item : raw) records.add(decode(item));
            records.sort(Comparator.comparing(m -> m.get("time")));
        }
        return records;
    }
}
