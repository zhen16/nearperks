package com.nearperks.utils;

import com.github.benmanes.caffeine.cache.Expiry;
import com.nearperks.entity.Shop;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/** Inclusive bounds in seconds, for data caches only. */
public enum CacheTtl {
    LOCAL_SHOP(25, 35),
    SHOP(1500, 2100),
    MISSING_SHOP(90, 150),
    ACTIVITY(240, 360),
    MISSING_ACTIVITY(25, 35);

    private final int min, max;

    CacheTtl(int min, int max) {
        this.min = min;
        this.max = max;
    }

    public long seconds() {
        return ThreadLocalRandom.current().nextInt(min, max + 1);
    }

    public static final Expiry<Long, Shop> LOCAL_EXPIRY = new Expiry<Long, Shop>() {
        @Override
        public long expireAfterCreate(Long key, Shop value, long now) {
            return TimeUnit.SECONDS.toNanos(LOCAL_SHOP.seconds());
        }

        @Override
        public long expireAfterUpdate(Long key, Shop value, long now, long remaining) {
            return expireAfterCreate(key, value, now);
        }

        @Override
        public long expireAfterRead(Long key, Shop value, long now, long remaining) {
            return remaining;
        }
    };
}
