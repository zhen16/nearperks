package com.nearperks.controller;

import com.nearperks.dto.Result;
import com.nearperks.utils.RedisConstants;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.*;
import com.nearperks.utils.UserHolder;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.List;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import com.nearperks.utils.CacheClient;
import com.nearperks.service.IShopService;
import com.nearperks.entity.Shop;

/** Isolated synthetic identities, enabled only in the local demo profile. */
@Profile("demo")
@RestController
public class DemoController {
    private final StringRedisTemplate redis;
    public DemoController(StringRedisTemplate redis) { this.redis = redis; }

    @javax.annotation.Resource private IShopService shops;
    @javax.annotation.Resource private CacheClient cache;

    @javax.annotation.Resource private JdbcTemplate db;

    @javax.annotation.Resource private com.nearperks.service.IVoucherOrderService orders;

    @javax.annotation.PostConstruct
    void initChecks() {
        db.execute("CREATE TABLE IF NOT EXISTS np_demo_order_check (" +
                "order_id BIGINT PRIMARY KEY, user_id BIGINT UNSIGNED NOT NULL, " +
                "returned_id BIGINT NOT NULL, order_count INT NOT NULL, checked_at DATETIME(3) NOT NULL)");
    }

    @PostMapping("/voucher-order/verify/{orderId}")
    public Result verify(@PathVariable("orderId") Long id) {
        if (UserHolder.getUser() == null) return Result.fail("请先登录");
        Long user = UserHolder.getUser().getId();
        List<Long> vouchers = db.queryForList(
            "SELECT voucher_id FROM tb_voucher_order WHERE id=? AND user_id=?", Long.class, id, user);
        if (vouchers.isEmpty()) return Result.fail("暂无本人订单记录");
        Long voucher = vouchers.get(0);
        Object original = redis.opsForHash().get("np:seckill:buyers:" + voucher, user.toString());
        if (!id.toString().equals(original)) return Result.fail("原购买记录不可用，已停止重复提交");
        Result repeated = orders.seckillVoucher(voucher);
        if (!Boolean.TRUE.equals(repeated.getSuccess())) return repeated;
        long returned = Long.parseLong((String) repeated.getData());
        db.update("INSERT INTO np_demo_order_check(order_id,user_id,returned_id,order_count,checked_at) " +
            "SELECT ?,?,?,COUNT(*),NOW(3) FROM tb_voucher_order WHERE user_id=? AND voucher_id=? " +
            "ON DUPLICATE KEY UPDATE returned_id=?,order_count=VALUES(order_count),checked_at=NOW(3)",
            id,user,returned,user,voucher,returned);
        return receipt(id);
    }

    @ExceptionHandler(com.nearperks.activity.UserRateLimiter.TooManyRequests.class)
    @ResponseStatus(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS)
    public Result rateLimited() {
        return Result.fail("请求过于频繁，请稍后重试");
    }

    @GetMapping("/demo/receipt/{orderId}")
    public Result receipt(@PathVariable("orderId") Long id) {
        if (UserHolder.getUser() == null) return Result.fail("请先登录");
        Long user = UserHolder.getUser().getId();
        List<Long> vouchers = db.queryForList(
            "SELECT voucher_id FROM tb_voucher_order WHERE id=? AND user_id=?", Long.class, id, user);
        if (vouchers.isEmpty()) return Result.fail("暂无本人订单记录");
        Long voucher = vouchers.get(0);
        Integer count = db.queryForObject(
            "SELECT COUNT(*) FROM tb_voucher_order WHERE user_id=? AND voucher_id=?", Integer.class, user, voucher);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("orderId", id.toString());
        result.put("voucherId", voucher.toString());
        result.put("count", count);
        result.put("stockReturned", false);
        db.query("SELECT status,expires_at,stock_returned FROM tb_order_payment " +
                "WHERE order_id=? AND user_id=? AND voucher_id=?", rs -> {
            result.put("paymentStatus", rs.getString(1));
            result.put("expiresAt", rs.getTimestamp(2).toInstant().toString());
            result.put("stockReturned", rs.getBoolean(3));
        }, id, user, voucher);
        db.query("SELECT returned_id,order_count,checked_at FROM np_demo_order_check WHERE order_id=? AND user_id=?",
            rs -> {
                result.put("returnedId", rs.getString(1));
                result.put("checkedCount", rs.getInt(2));
                result.put("checkedAt", rs.getString(3));
            }, id, user);
        return Result.ok(result);
    }

    @javax.annotation.Resource private org.springframework.kafka.config.KafkaListenerEndpointRegistry registry;

    @GetMapping("/demo/status")
    public Result status() {
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("localSize", cache.localSize());
        try {
            Long unpaid = db.queryForObject(
                    "SELECT COUNT(*) FROM tb_order_payment WHERE status='UNPAID'", Long.class);
            result.put("database", true);
            result.put("unpaid", unpaid);
        } catch (RuntimeException ex) {
            result.put("database", false);
        }
        try {
            Long pending = redis.opsForZSet().size("np:seckill:due");
            result.put("redis", pending != null);
            result.put("pending", pending);
            result.put("alerts", redis.opsForZSet().size("np:seckill:alerts"));
        } catch (RuntimeException ex) {
            result.put("redis", false);
        }
        boolean running = registry.getListenerContainers().stream().anyMatch(c ->
            c.isRunning() && "nearperks-order-writers".equals(c.getGroupId()));
        result.put("consumer", running);
        return Result.ok(result);
    }

    @GetMapping("/demo/shop-read")
    public Result readShop(@RequestParam(value="shopId", defaultValue="1") Long id,
                           @RequestParam(value="start", defaultValue="auto") String startAt) {
        if ((id < 1 || (id > 14 && id < 201) || id > 206) || !startAt.matches("auto|local|redis|db")) return Result.fail("请选择体验店铺与读取方式");
        List<String> path = new ArrayList<>();
        long start = System.nanoTime();
        try {
            Shop shop = "auto".equals(startAt) ? cache.getShop(id, shops::getById, path)
                    : cache.compare(id, shops::getById, path, startAt);
            long micros = (System.nanoTime() - start) / 1000;
            if (shop == null) return Result.fail("店铺不存在");
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("path", path);
            result.put("micros", micros);
            result.put("name", shop.getName());
            return Result.ok(result);
        } catch (CacheClient.BusyException ex) {
            return Result.fail("店铺加载中，请稍后再试");
        }
    }
}
