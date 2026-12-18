package com.nearperks;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.nearperks.entity.Shop;
import com.nearperks.utils.CacheTtl;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CacheTtlTest {
    @Test
    void eachWriteSamplesWithinItsOwnBounds() {
        check(CacheTtl.LOCAL_SHOP, 25, 35);
        check(CacheTtl.SHOP, 1500, 2100);
        check(CacheTtl.MISSING_SHOP, 90, 150);
        check(CacheTtl.ACTIVITY, 240, 360);
        check(CacheTtl.MISSING_ACTIVITY, 25, 35);
    }

    private void check(CacheTtl policy, int min, int max) {
        Set<Long> values = new HashSet<>();
        for (int i = 0; i < 10000; i++) {
            long value = policy.seconds();
            assertTrue(value >= min && value <= max);
            values.add(value);
        }
        assertTrue(values.size() > 1);
    }

    @Test
    void batchExpiresInStagesAndReadsDoNotRenewEntries() {
        AtomicLong clock = new AtomicLong();
        Cache<Long, Shop> cache = Caffeine.newBuilder().ticker(clock::get)
                .expireAfter(CacheTtl.LOCAL_EXPIRY).build();
        for (long i = 0; i < 1000; i++) cache.put(i, new Shop());
        assertEquals(1000, live(cache, clock, 24));
        cache.put(0L, new Shop());
        int mid = live(cache, clock, 30);
        assertTrue(mid > 1 && mid < 1000);
        assertEquals(1, live(cache, clock, 36));
        assertNotNull(cache.getIfPresent(0L));
        assertEquals(0, live(cache, clock, 60));
    }

    private int live(Cache<Long, Shop> cache, AtomicLong clock, int second) {
        clock.set(TimeUnit.SECONDS.toNanos(second));
        int live = 0;
        for (long i = 0; i < 1000; i++) if (cache.getIfPresent(i) != null) live++;
        return live;
    }
}
