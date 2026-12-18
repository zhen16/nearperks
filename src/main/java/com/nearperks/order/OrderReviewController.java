package com.nearperks.order;

import com.nearperks.dto.Result;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/ops/orders")
public class OrderReviewController {
    private final OrderRecovery recovery;
    private final StringRedisTemplate redis;
    private final JdbcTemplate db;


    public OrderReviewController(OrderRecovery recovery,StringRedisTemplate redis,JdbcTemplate db) {
        this.recovery=recovery;
        this.redis=redis;
        this.db=db;
    }

    @GetMapping("/alerts")
    public Result alerts() {
        return Result.ok(redis.opsForZSet().range(OrderRecovery.ALERTS,0,99));
    }

    @PostMapping("/{id}/recheck")
    public Result recheck(@PathVariable("id") long id) {
        String number = Long.toString(id);
        if (redis.opsForZSet().score(OrderRecovery.ALERTS,number)==null &&
                redis.opsForZSet().score(OrderRedis.AUDIT,number)==null &&
                !Boolean.TRUE.equals(redis.hasKey("np:seckill:reservation:"+number))) {
            return Result.fail("未找到待核对记录");
        }
        return Result.ok(recovery.check(number));
    }

    @GetMapping("/stock/{voucher}")
    public Result stock(@PathVariable("voucher") long voucher) {
        List<Integer> values=db.queryForList("SELECT stock FROM tb_seckill_voucher WHERE voucher_id=?",Integer.class,voucher);
        if (values.isEmpty()) return Result.fail("找不到活动");
        String available=redis.opsForValue().get("np:seckill:stock:"+voucher);
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("mysql",values.get(0));
        result.put("redis",available);
        result.put("match",values.get(0).toString().equals(available));
        return Result.ok(result);
    }
}
