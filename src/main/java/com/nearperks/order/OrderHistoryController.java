package com.nearperks.order;

import com.nearperks.dto.Result;
import com.nearperks.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** Always authorize against the reservation or database before reading any telemetry. */
@RestController
@RequestMapping("/voucher-order/history")
@Slf4j
public class OrderHistoryController {
    private final JdbcTemplate db;
    private final OrderRedis redis;
    private final OrderJournal journal;

    public OrderHistoryController(JdbcTemplate db, OrderRedis redis, OrderJournal journal) {
        this.db = db;
        this.redis = redis;
        this.journal = journal;
    }

    @GetMapping
    public Result list() {
        if (UserHolder.getUser() == null) return Result.fail("请先登录");
        long user = UserHolder.getUser().getId();
        Map<String,Map<String,Object>> rows = committed(user, null);
        try {
            for (String id : journal.recent(user)) {
                if (!rows.containsKey(id)) {
                    Map<String,Object> row = reservation(user, Long.parseLong(id));
                    if (row != null) rows.put(id, row);
                }
            }
        } catch (RuntimeException ex) {
            log.warn("预扣索引不可用，展示已提交记录", ex);
        }
        List<Map<String,Object>> result = new ArrayList<>(rows.values());
        result.sort(Comparator.<Map<String,Object>, String>comparing(row -> (String)row.get("createdAt"))
                .thenComparingLong(row -> Long.parseLong((String)row.get("id"))).reversed());
        return Result.ok(result.subList(0, Math.min(50, result.size())));
    }

    @GetMapping("/{id}")
    public Result detail(@PathVariable("id") long id) {
        if (UserHolder.getUser() == null) return Result.fail("请先登录");
        long user = UserHolder.getUser().getId();
        Map<String,Object> row = committed(user, id).get(String.valueOf(id));
        if (row == null) row = reservation(user, id);
        return row == null ? Result.fail("订单不存在") : Result.ok(row);
    }

    private Map<String,Map<String,Object>> committed(long user, Long id) {
        String filter = id == null ? "" : " AND order_id=?";
        String legacyFilter = id == null ? "" : " AND o.id=?";
        String sql = "SELECT x.id,x.voucher_id,x.status,x.created_at,v.title,v.pay_value,s.name,p.status,p.expires_at,p.stock_returned FROM (" +
                "SELECT order_id AS id,voucher_id,status,created_at FROM tb_order_result WHERE user_id=?" + filter +
                " UNION ALL SELECT o.id,o.voucher_id,'SUCCESS',o.create_time FROM tb_voucher_order o " +
                "WHERE o.user_id=?" + legacyFilter +
                " AND NOT EXISTS (SELECT 1 FROM tb_order_result r WHERE r.order_id=o.id)" +
                ") x LEFT JOIN tb_order_payment p ON p.order_id=x.id " +
                "LEFT JOIN tb_voucher v ON v.id=x.voucher_id LEFT JOIN tb_shop s ON s.id=v.shop_id " +
                "ORDER BY x.created_at DESC,x.id DESC LIMIT 50";
        Object[] args = id == null ? new Object[]{user,user} : new Object[]{user,id,user,id};
        Map<String,Map<String,Object>> rows = new LinkedHashMap<>();
        List<Map<String,Object>> stored = db.query(sql, args, (rs, n) -> {
            Map<String,Object> row = new LinkedHashMap<>();
            row.put("id", rs.getString(1));
            row.put("voucherId", rs.getLong(2));
            row.put("status", rs.getString(3));
            row.put("createdAt", OrderJournal.FORMAT.format(rs.getTimestamp(4).toInstant()));
            row.put("title", rs.getString(5));
            row.put("payValue", rs.getObject(6));
            row.put("shopName", rs.getString(7));
            row.put("paymentStatus", rs.getString(8));
            if (rs.getTimestamp(9) != null) row.put("expiresAt", rs.getTimestamp(9).toInstant().toString());
            row.put("stockReturned", rs.getBoolean(10));
            return row;
        });
        for (Map<String,Object> row : stored) {
            if (id != null) attachEvents(row);
            rows.put((String)row.get("id"), row);
        }
        return rows;
    }

    private Map<String,Object> reservation(long user, long id) {
        Reservation r = redis.find(id);
        if (r == null || r.getUserId() != user) return null;
        Map<String,Object> row = new LinkedHashMap<>();
        row.put("id", String.valueOf(id));
        row.put("voucherId", r.getVoucherId());
        row.put("status", r.getStatus());
        row.put("createdAt", "");
        row.put("stockReturned", false);
        db.query("SELECT v.title,v.pay_value,s.name FROM tb_voucher v LEFT JOIN tb_shop s ON s.id=v.shop_id WHERE v.id=?",
                rs -> {
                    row.put("title", rs.getString(1));
                    row.put("payValue", rs.getObject(2));
                    row.put("shopName", rs.getString(3));
                }, r.getVoucherId());
        attachEvents(row);
        return row;
    }

    private void attachEvents(Map<String,Object> row) {
        List<Map<String,String>> events = Collections.emptyList();
        try {
            events = journal.events((String)row.get("id"));
            for (Map<String,String> event : events) {
                if ("RESERVED".equals(event.get("type"))) {
                    row.put("createdAt", event.get("time"));
                    break;
                }
            }
        } catch (RuntimeException ex) {
            log.debug("订单回执暂不可用", ex);
        }
        row.put("events", events);
    }
}
