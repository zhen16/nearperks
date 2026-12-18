package com.nearperks.cache;

import com.nearperks.utils.CacheClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
@Slf4j
public class ShopInvalidation {
    private static final String TOPIC = "nearperks-cache";
    private final CacheClient cache;
    private final KafkaTemplate<String, String> kafka;

    public ShopInvalidation(CacheClient cache, KafkaTemplate<String, String> kafka) {
        this.cache = cache;
        this.kafka = kafka;
    }

    public void afterCommit(Long id) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                evictAndPublish(id);
            }
        });
    }

    private void evictAndPublish(Long id) {
        try {
            cache.invalidateShared(id);
        } catch (RuntimeException e) {
            log.error("商铺 {} 已提交，Redis 缓存清理失败", id, e);
        }
        cache.invalidateLocal(id);
        String value = id.toString();
        try {
            kafka.send(TOPIC, value, value).addCallback(
                    result -> log.debug("已发送商铺 {} 缓存失效通知", id),
                    error -> log.error("商铺 {} 缓存失效通知发送失败", id, error));
        } catch (RuntimeException e) {
            log.error("商铺 {} 缓存失效通知发送失败", id, e);
        }
    }

    @KafkaListener(topics = TOPIC, groupId = "nearperks-cache-#{T(java.util.UUID).randomUUID().toString()}")
    public void receive(String value) {
        try {
            cache.invalidateLocal(Long.valueOf(value));
        } catch (NumberFormatException e) {
            log.warn("忽略无效的商铺缓存失效通知，商铺 ID 应为整数");
        }
    }
}
