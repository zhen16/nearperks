package com.nearperks.order;

import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import static com.nearperks.order.OrderJournal.Event.*;

@Component
@EnableScheduling
@Slf4j
public class OrderDelivery {
    static final String TOPIC = "nearperks-orders";
    @javax.annotation.Resource private OrderRecovery recovery;
    private final OrderRedis redis;
    private final KafkaTemplate<String, String> kafka;
    private final OrderTransaction transaction;

    public OrderDelivery(OrderRedis redis, KafkaTemplate<String, String> kafka, OrderTransaction transaction) {
        this.redis = redis;
        this.kafka = kafka;
        this.transaction = transaction;
    }

    @Scheduled(fixedDelay = 250)
    public void publish() {
        for (String id : redis.claim()) {
            try {
                if (redis.skipSend(id)) {
                    recovery.check(id);
                    continue;
                }
                // 只传订单号，消费者从预扣记录获取可信的用户和券信息。
                kafka.send(TOPIC, id, id).addCallback(result -> {
                    String receipt = "";
                    if (result != null && result.getRecordMetadata() != null) {
                        receipt = " · 分区 " + result.getRecordMetadata().partition()
                                + "，偏移量 " + result.getRecordMetadata().offset();
                    }
                    redis.event(id, KAFKA_ACK, receipt);
                }, ex -> {
                    redis.event(id, DELIVERY_ERROR, "");
                    log.warn("订单 {} 投递失败，等待重投", id, ex);
                });
            } catch (RuntimeException ex) {
                redis.event(id, DELIVERY_ERROR, "");
                log.warn("订单 {} 发送异常，等待重投", id, ex);
                // broker 不可用时 send 可能阻塞，剩余订单租期届满后重试。
                break;
            }
        }
    }

    @KafkaListener(topics = TOPIC, groupId = "nearperks-order-writers",
            autoStartup = "${nearperks.order.consumer-enabled:true}")
    public void consume(String message) {
        Reservation r = redis.find(Long.parseLong(message));
        if (r == null) {
            log.error("找不到预扣记录，请核对订单 {}", message);
            recovery.check(message);
            return;
        }
        if (!"PENDING".equals(r.getStatus())) {
            redis.event(message, REPLAY, "");
            return;
        }
        redis.event(message, CONSUMED, "");
        // 事务代理返回时数据库已提交。此后 Redis 故障可由重投恢复。
        String state = transaction.settle(r);
        redis.event(message, DB_COMMITTED, " · " + state);
        redis.finish(r, state);
        redis.event(message, FINALIZED, "FAILED".equals(state) ? " · 已补偿" : " · 成功");
    }
}
