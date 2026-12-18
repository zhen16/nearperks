package com.nearperks.utils;

import cn.hutool.json.JSONUtil;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.nearperks.entity.Shop;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static com.nearperks.utils.RedisConstants.*;

@Component
@Slf4j
public class CacheClient {
    private enum Mode { LOCAL, REDIS, DB }

    private final Cache<Long, Shop> local = Caffeine.newBuilder()
            .maximumSize(10000)
            .expireAfter(CacheTtl.LOCAL_EXPIRY)
            .build();
    private final StringRedisTemplate redis;
    private final RedissonClient redisson;
    private final Mode mode;

    public CacheClient(StringRedisTemplate redis, RedissonClient redisson,
                       @Value("${nearperks.cache.mode:local}") String mode) {
        this.redis = redis;
        this.redisson = redisson;
        this.mode = Mode.valueOf(mode.trim().toUpperCase(Locale.ROOT));
    }

    public Shop getShop(Long id, Function<Long, Shop> loader) {
        return getShop(id, loader, null);
    }

    // The optional trace belongs to one demo request. Record only layers actually visited.
    public Shop getShop(Long id, Function<Long, Shop> loader, java.util.List<String> trace) {
        return read(id, loader, trace, mode);
    }

    /** Demo controls the starting layer without modifying the configured cache policy. */
    public Shop compare(Long id, Function<Long, Shop> loader, java.util.List<String> trace, String start) {
        return read(id, loader, trace, Mode.valueOf(start.toUpperCase(Locale.ROOT)));
    }

    private Shop read(Long id, Function<Long, Shop> loader, java.util.List<String> trace, Mode policy) {
        if (policy == Mode.DB) {
            if (trace != null) trace.add("MySQL");
            return loader.apply(id);
        }
        if (policy == Mode.REDIS) return loadShared(id, loader, trace);
        if (trace != null) trace.add("Caffeine");
        return local.get(id, key -> loadShared(key, loader, trace));
    }

    private Shop loadShared(Long id, Function<Long, Shop> loader, java.util.List<String> trace) {
        if (trace != null) trace.add("Redis");
        String key = CACHE_SHOP_KEY + id;
        String cached = read(key);
        if (cached != null) {
            return decode(cached);
        }
        RLock lock = redisson.getLock(LOCK_SHOP_KEY + id);
        try {
            if (!lock.tryLock(300, TimeUnit.MILLISECONDS)) {
                cached = read(key);
                if (cached != null) {
                    return decode(cached);
                }
                throw new BusyException();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusyException();
        }
        try {
            cached = read(key);
            if (cached != null) {
                return decode(cached);
            }
            if (trace != null) trace.add("MySQL");
            Shop shop = loader.apply(id);
            write(key, shop, CacheTtl.SHOP.seconds(), TimeUnit.SECONDS);
            return shop;
        } finally {
            lock.unlock();
        }
    }

    private String read(String key) {
        String json = redis.opsForValue().get(key);
        // 旧逻辑过期条目没有物理 TTL，首次访问时在锁内重建。
        return json != null && json.contains("\"expireTime\":") ? null : json;
    }

    private Shop decode(String json) {
        return json.isEmpty() ? null : JSONUtil.toBean(json, Shop.class);
    }

    private void write(String key, Shop shop, long ttl, TimeUnit unit) {
        if (shop == null) {
            redis.opsForValue().set(key, "", CacheTtl.MISSING_SHOP.seconds(), TimeUnit.SECONDS);
        } else {
            redis.opsForValue().set(key, JSONUtil.toJsonStr(shop), ttl, unit);
        }
    }

    // 兼容原手动预热测试，统一使用物理过期。
    @Deprecated
    public void setWithLogicalExpire(String key, Shop shop, Long ttl, TimeUnit unit) {
        write(key, shop, ttl, unit);
    }

    public long localSize() { return local.estimatedSize(); }

    public void invalidateLocal(Long id) {
        local.invalidate(id);
    }

    public void invalidateShared(Long id) {
        RLock lock = redisson.getLock(LOCK_SHOP_KEY + id);
        boolean locked = false;
        try {
            try {
                locked = lock.tryLock(1, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (!locked) {
                log.warn("商铺 {} 等待重建锁超时或中断，直接删除缓存", id);
            }
            redis.delete(CACHE_SHOP_KEY + id);
        } finally {
            if (locked) {
                lock.unlock();
            }
        }
    }

    public static class BusyException extends RuntimeException {
    }
}
