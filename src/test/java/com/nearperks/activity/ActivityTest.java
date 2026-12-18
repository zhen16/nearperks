package com.nearperks.activity;

import com.nearperks.config.WebExceptionAdvice;
import com.nearperks.controller.VoucherOrderController;
import com.nearperks.entity.SeckillVoucher;
import com.nearperks.service.ISeckillVoucherService;
import com.nearperks.service.IVoucherOrderService;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SuppressWarnings("unchecked")
class ActivityTest {
    private static final String KEY = "np:seckill:activity:101";
    private static final String VALUE = "2026-01-01T09:00/2026-01-01T12:00";
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final ValueOperations<String, String> ops = mock(ValueOperations.class);
    private final ISeckillVoucherService db = mock(ISeckillVoucherService.class);
    private final ActivityCache cache = new ActivityCache(redis, db);

    ActivityTest() {
        when(redis.opsForValue()).thenReturn(ops);
    }

    @Test
    void onlyWindowIsCached() {
        LocalDateTime start = LocalDateTime.parse("2026-01-01T09:00");
        when(db.getById(101L)).thenReturn(new SeckillVoucher().setVoucherId(101L)
                .setStock(42).setBeginTime(start).setEndTime(start.plusHours(3)));
        when(ops.get(KEY)).thenReturn(null, VALUE);
        SeckillVoucher first = cache.getById(101L);
        assertNull(first.getStock());
        assertEquals(first, cache.getById(101L));
        verify(ops).set(eq(KEY), eq(VALUE), longThat(v -> v >= 240 && v <= 360), eq(TimeUnit.SECONDS));
        verify(db).getById(101L);
    }

    @Test
    void missingWindowIsShortLivedAndEvictable() {
        when(ops.get(KEY)).thenReturn(null, "");
        assertNull(cache.getById(101L));
        assertNull(cache.getById(101L));
        verify(db).getById(101L);
        verify(ops).setIfAbsent(eq(KEY), eq(""), longThat(v -> v >= 25 && v <= 35), eq(TimeUnit.SECONDS));
        cache.invalidate(101L);
        verify(redis).delete(KEY);
    }

    @Test
    void userKeyAndConfiguredThresholdArePassedToLua() {
        UserRateLimiter limiter = new UserRateLimiter(redis, 24);
        when(redis.execute(org.mockito.ArgumentMatchers.<RedisScript<Long>>any(),
                eq(Collections.singletonList("np:seckill:rate:7")), eq("24"))).thenReturn(1L, 0L);
        limiter.check(7L);
        assertThrows(UserRateLimiter.TooManyRequests.class, () -> limiter.check(7L));
        assertThrows(IllegalArgumentException.class, () -> new UserRateLimiter(redis, 0));
    }

    @Test
    void controllerReturns429WithResult() throws Exception {
        IVoucherOrderService orders = mock(IVoucherOrderService.class);
        when(orders.seckillVoucher(101L)).thenThrow(new UserRateLimiter.TooManyRequests());
        MockMvcBuilders.standaloneSetup(new VoucherOrderController(orders))
                .setControllerAdvice(new WebExceptionAdvice()).build()
                .perform(post("/voucher-order/seckill/101"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorMsg").value("请求过于频繁，请稍后重试"));
    }
}
