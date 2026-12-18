package com.nearperks.activity;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.Collections;

@Component
public class UserRateLimiter {
    private static final DefaultRedisScript<Long> LIMIT = new DefaultRedisScript<>();
    static {
        LIMIT.setLocation(new ClassPathResource("seckill-rate.lua"));
        LIMIT.setResultType(Long.class);
    }

    private final StringRedisTemplate redis;
    private final int limit;

    public UserRateLimiter(StringRedisTemplate redis,
                           @Value("${nearperks.seckill.user-limit:20}") int limit) {
        if (limit < 1) throw new IllegalArgumentException("秒杀用户限额必须大于零");
        this.redis = redis;
        this.limit = limit;
    }

    public void check(Long userId) {
        Long allowed = redis.execute(LIMIT, Collections.singletonList("np:seckill:rate:" + userId),
                Integer.toString(limit));
        if (allowed == null) throw new IllegalStateException("秒杀限流结果为空");
        if (allowed == 0L) throw new TooManyRequests();
    }

    public static class TooManyRequests extends RuntimeException {
    }
}
