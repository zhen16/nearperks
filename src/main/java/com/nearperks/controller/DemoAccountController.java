package com.nearperks.controller;

import com.nearperks.dto.Result;
import com.nearperks.dto.UserDTO;
import com.nearperks.utils.RedisConstants;
import com.nearperks.utils.UserHolder;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import javax.annotation.PostConstruct;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Browser-owned guests. Never accept a user id alone as proof of ownership. */
@Profile("demo")
@RestController
public class DemoAccountController {
    private final JdbcTemplate db;
    private final StringRedisTemplate redis;

    public DemoAccountController(JdbcTemplate db, StringRedisTemplate redis) {
        this.db = db;
        this.redis = redis;
    }

    @PostConstruct
    void init() {
        db.execute("CREATE TABLE IF NOT EXISTS np_demo_account (" +
            "user_id BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY, device_hash CHAR(64), " +
            "created_at DATETIME DEFAULT CURRENT_TIMESTAMP, INDEX(device_hash)) AUTO_INCREMENT=2000000000");
        db.execute("CREATE TABLE IF NOT EXISTS np_demo_device (" +
            "device_hash CHAR(64) PRIMARY KEY, active_id BIGINT UNSIGNED NOT NULL, expires_at DATETIME NOT NULL)");
    }

    private static String random() { return UUID.randomUUID().toString().replace("-", ""); }

    private static String digest(String key) {
        try {
            byte[] bytes = java.security.MessageDigest.getInstance("SHA-256").digest(key.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return String.format("%064x",new java.math.BigInteger(1,bytes));
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private long create(String hash) {
        db.update("INSERT INTO np_demo_account(device_hash) VALUES (?)", hash);
        return db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private String issue(long id) {
        String token = random();
        String key = RedisConstants.LOGIN_USER_KEY + token;
        Map<String,String> fields = new HashMap<>();
        fields.put("id", Long.toString(id));
        fields.put("nickName", "体验用户 " + id % 1000000000L);
        redis.opsForHash().putAll(key, fields);
        redis.expire(key, RedisConstants.LOGIN_USER_TTL, TimeUnit.MINUTES);
        return token;
    }

    // Keep the original token-only API for standalone test clients.
    @Transactional
    @PostMapping("/demo/login")
    public Result login() {
        return Result.ok(issue(create(null)));
    }

    @Transactional
    @PostMapping(value="/demo/account", headers="X-NearPerks-Client=browser")
    public Result account(@RequestParam("action") String action,
                          @RequestParam(value="id", required=false) Long target,
                          @CookieValue(value="np_device", defaultValue="") String cookie,
                          HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        String flags = "; Path=/demo/account; HttpOnly; SameSite=Strict" + (request.isSecure()?"; Secure":"");
        String hash = digest(cookie);
        List<Long> active = cookie.matches("[0-9a-f]{32}") ? db.queryForList(
            "SELECT active_id FROM np_demo_device WHERE device_hash=? AND expires_at>NOW() FOR UPDATE",
            Long.class, hash) : Collections.emptyList();
        UserDTO caller = UserHolder.getUser();
        if ("logout".equals(action)) {
            if (!active.isEmpty()) {
                revoke(active.get(0));
                db.update("DELETE FROM np_demo_device WHERE device_hash=?",hash);
            }
            response.addHeader("Set-Cookie","np_device=; Max-Age=0"+flags);
            return Result.ok();
        }
        long current;
        if (active.isEmpty()) {
            boolean legacy = caller != null && "体验用户".equals(caller.getNickName())
                    && caller.getId()>=1000000000L && caller.getId()<2000000000L;
            if (!"login".equals(action) && !"resume".equals(action)) return Result.fail("请重新登录");
            if (!legacy && "resume".equals(action)) return Result.ok();
            cookie = random();
            hash = digest(cookie);
            if (legacy) {
                current = caller.getId();
                db.update("INSERT INTO np_demo_account(user_id,device_hash) VALUES (?,?)",current,hash);
                redis.delete(RedisConstants.LOGIN_USER_KEY + request.getHeader("authorization"));
            } else current = create(hash);
            db.update("INSERT INTO np_demo_device VALUES (?,?,DATE_ADD(NOW(), INTERVAL 7 DAY))",hash,current);
        } else current = active.get(0);

        List<Long> ids = db.queryForList("SELECT user_id FROM np_demo_account WHERE device_hash=? ORDER BY user_id",Long.class,hash);
        if ("new".equals(action) || "switch".equals(action)) {
            if ("new".equals(action)) {
                if (ids.size()>=5) return Result.fail("本浏览器最多保留 5 个体验账号");
                target = create(hash);
                ids.add(target);
            }
            if (!ids.contains(target)) return Result.fail("请选择当前浏览器的体验账号");
            revoke(current);
            current = target;
        } else if (!"resume".equals(action) && !"login".equals(action)) return Result.fail("未知操作");
        db.update("UPDATE np_demo_device SET active_id=?,expires_at=DATE_ADD(NOW(),INTERVAL 7 DAY) WHERE device_hash=?",current,hash);
        response.addHeader("Set-Cookie","np_device="+cookie+"; Max-Age=604800"+flags);
        String link = "np:demo:session:"+current;
        String token = redis.opsForValue().get(link);
        if (token==null || !Long.toString(current).equals(redis.opsForHash().get(RedisConstants.LOGIN_USER_KEY+token,"id"))) {
            token = issue(current);
        }
        redis.opsForValue().set(link,token,8,TimeUnit.DAYS);
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("id",current);
        result.put("ids",ids);
        result.put("token",token);
        return Result.ok(result);
    }

    private void revoke(long id) {
        String link = "np:demo:session:"+id;
        String token = redis.opsForValue().get(link);
        if (token!=null) redis.delete(RedisConstants.LOGIN_USER_KEY+token);
        redis.delete(link);
    }
}
