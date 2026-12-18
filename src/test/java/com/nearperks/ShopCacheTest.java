package com.nearperks;

import com.nearperks.cache.ShopInvalidation;
import com.nearperks.entity.Shop;
import com.nearperks.utils.CacheClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.concurrent.SettableListenableFuture;

import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SuppressWarnings("unchecked")
class ShopCacheTest {
    private static final String KEY = "np:cache:shop:9";
    private static final String JSON = "{\"id\":9,\"name\":\"茶馆\"}";
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final ValueOperations<String, String> ops = mock(ValueOperations.class);
    private final RedissonClient redisson = mock(RedissonClient.class);
    private final RLock lock = mock(RLock.class);
    private final Function<Long, Shop> db = mock(Function.class);
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final CacheClient client = new CacheClient(redis, redisson, "local");
    private final ShopInvalidation events = new ShopInvalidation(client, kafka);

    @BeforeEach
    void prepare() throws InterruptedException {
        when(redis.opsForValue()).thenReturn(ops);
        when(redisson.getLock("np:lock:shop:9")).thenReturn(lock);
        when(lock.tryLock(300, TimeUnit.MILLISECONDS)).thenReturn(true);
        when(lock.tryLock(1, TimeUnit.SECONDS)).thenReturn(true);
    }

    @Test
    void negativeHitOnlyInRedis() {
        when(ops.get(KEY)).thenReturn(null, null, "");
        assertNull(client.getShop(9L, db));
        assertNull(client.getShop(9L, db));
        verify(db).apply(9L);
        verify(ops, times(3)).get(KEY);
        verify(ops).set(eq(KEY), eq(""), longThat(v -> v >= 90 && v <= 150), eq(TimeUnit.SECONDS));
    }

    @Test
    void coldLoadThenLocalHit() {
        Shop shop = new Shop().setId(9L);
        when(db.apply(9L)).thenReturn(shop);
        assertSame(shop, client.getShop(9L, db));
        assertSame(shop, client.getShop(9L, db));
        verify(ops, times(2)).get(KEY);
        verify(ops).set(eq(KEY), contains("\"id\":9"), longThat(v -> v >= 1500 && v <= 2100), eq(TimeUnit.SECONDS));
        verify(lock).unlock();
    }

    @Test
    void doubleCheckSeesOtherWriter() {
        when(ops.get(KEY)).thenReturn(null, JSON);
        assertEquals("茶馆", client.getShop(9L, db).getName());
        verifyNoInteractions(db);
        verify(lock).unlock();
    }

    @Test
    void timeoutChecksRedisWithoutLoadingOrUnlocking() throws InterruptedException {
        when(lock.tryLock(300, TimeUnit.MILLISECONDS)).thenReturn(false);
        assertThrows(CacheClient.BusyException.class, () -> client.getShop(9L, db));
        verify(ops, times(2)).get(KEY);
        verifyNoInteractions(db);
        verify(lock, never()).unlock();
    }

    @Test
    void databaseErrorIsNotCached() {
        when(db.apply(9L)).thenThrow(new IllegalStateException());
        assertThrows(IllegalStateException.class, () -> client.getShop(9L, db));
        verify(ops, times(2)).get(KEY);
        verifyNoMoreInteractions(ops);
        verify(lock).unlock();
    }

    @Test
    void redisModeSkipsLocal() {
        CacheClient shared = new CacheClient(redis, redisson, "redis");
        when(ops.get(KEY)).thenReturn(JSON);
        shared.getShop(9L, db);
        shared.getShop(9L, db);
        verify(ops, times(2)).get(KEY);
        verifyNoInteractions(db);
    }

    @Test
    void dbModeBypassesBothCaches() {
        CacheClient direct = new CacheClient(redis, redisson, "db");
        direct.getShop(9L, db);
        direct.getShop(9L, db);
        verify(db, times(2)).apply(9L);
        verifyNoInteractions(ops, lock);
    }

    @Test
    void remoteMessageEvictsOnlyLocal() {
        when(ops.get(KEY)).thenReturn(JSON, "");
        assertNotNull(client.getShop(9L, db));
        events.receive("9");
        events.receive("9");
        assertNull(client.getShop(9L, db));
        verify(redis, never()).delete(KEY);
        verifyNoInteractions(kafka);
    }

    private TransactionSynchronization register() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            events.afterCommit(9L);
            verify(redis, never()).delete(KEY);
            verifyNoInteractions(kafka);
            return TransactionSynchronizationManager.getSynchronizations().get(0);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void rollbackLeavesCachesIntact() {
        register().afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
        verify(redis, never()).delete(KEY);
        verifyNoInteractions(kafka);
    }

    @Test
    void commitEvictsBothAndPublishes() {
        when(kafka.send("nearperks-cache", "9", "9"))
                .thenReturn(new SettableListenableFuture<SendResult<String, String>>());
        when(ops.get(KEY)).thenReturn(JSON, "");
        assertNotNull(client.getShop(9L, db));
        register().afterCommit();
        verify(redis).delete(KEY);
        verify(kafka).send("nearperks-cache", "9", "9");
        assertNull(client.getShop(9L, db));
    }
}
