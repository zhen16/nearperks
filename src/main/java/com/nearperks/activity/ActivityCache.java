package com.nearperks.activity;

import com.nearperks.utils.CacheTtl;
import com.nearperks.entity.SeckillVoucher;
import com.nearperks.service.ISeckillVoucherService;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;

@Component
public class ActivityCache {
    private static final String PREFIX = "np:seckill:activity:";
    private final StringRedisTemplate redis;
    private final ISeckillVoucherService vouchers;

    public ActivityCache(StringRedisTemplate redis, ISeckillVoucherService vouchers) {
        this.redis = redis;
        this.vouchers = vouchers;
    }

    public SeckillVoucher getById(Long id) {
        String key = PREFIX + id;
        String value = redis.opsForValue().get(key);
        if (value != null) {
            if (value.isEmpty()) return null;
            String[] times = value.split("/", 2);
            return window(id, LocalDateTime.parse(times[0]), LocalDateTime.parse(times[1]));
        }
        SeckillVoucher source = vouchers.getById(id);
        if (source == null || source.getBeginTime() == null || source.getEndTime() == null) {
            redis.opsForValue().setIfAbsent(key, "", CacheTtl.MISSING_ACTIVITY.seconds(), TimeUnit.SECONDS);
            return null;
        }
        LocalDateTime begin = source.getBeginTime();
        LocalDateTime end = source.getEndTime();
        redis.opsForValue().set(key, begin + "/" + end, CacheTtl.ACTIVITY.seconds(), TimeUnit.SECONDS);
        return window(id, begin, end);
    }

    private SeckillVoucher window(Long id, LocalDateTime begin, LocalDateTime end) {
        return new SeckillVoucher().setVoucherId(id).setBeginTime(begin).setEndTime(end);
    }

    public void invalidate(Long id) {
        redis.delete(PREFIX + id);
    }
}
