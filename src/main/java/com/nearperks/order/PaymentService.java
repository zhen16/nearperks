package com.nearperks.order;

import com.nearperks.dto.Result;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.annotation.PostConstruct;
import java.time.Instant;
import java.util.*;

/** Simulated payment. MySQL owns the state machine; Redis is a wake-up index and stock projection. */
@Slf4j
@Service
public class PaymentService {
    private static final String DUE = "np:payment:due";
    private static final DefaultRedisScript<Long> RELEASE = new DefaultRedisScript<>();
    static {
        RELEASE.setLocation(new ClassPathResource("order-release.lua"));
        RELEASE.setResultType(Long.class);
    }

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final StringRedisTemplate redis;
    private final int timeout;
    private final OrderJournal journal;

    public PaymentService(JdbcTemplate db, PlatformTransactionManager manager, StringRedisTemplate redis,
                          OrderJournal journal, @Value("${nearperks.payment.timeout-seconds:900}") int timeout) {
        if (timeout < 1) throw new IllegalArgumentException("支付超时必须大于零");
        this.db = db;
        this.tx = new TransactionTemplate(manager);
        this.redis = redis;
        this.timeout = timeout;
        this.journal = journal;
    }

    @PostConstruct
    public void init() {
        db.execute("CREATE TABLE IF NOT EXISTS tb_order_payment (" +
                "order_id BIGINT PRIMARY KEY,user_id BIGINT UNSIGNED NOT NULL,voucher_id BIGINT UNSIGNED NOT NULL," +
                "status ENUM('UNPAID','PAID','CANCELLED','CLOSED') NOT NULL," +
                "expires_at TIMESTAMP(3) NOT NULL,stock_returned BOOLEAN NOT NULL DEFAULT FALSE," +
                "updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)," +
                "KEY ix_expiry(status,expires_at),KEY ix_return(status,stock_returned,updated_at)) ENGINE=InnoDB");
    }

    // Called only when inserting a new order, inside OrderTransaction.settle's transaction.
    void open(long id, long user, long voucher) {
        int inserted = db.update("INSERT INTO tb_order_payment(order_id,user_id,voucher_id,status,expires_at) " +
                "VALUES(?,?,?,'UNPAID',TIMESTAMPADD(SECOND,?,CURRENT_TIMESTAMP(3)))", id, user, voucher, timeout);
        if (inserted != 1) throw new IllegalStateException("待支付记录未创建");
        long deadline = db.queryForObject("SELECT expires_at FROM tb_order_payment WHERE order_id=?",
                (rs,n) -> rs.getTimestamp(1).getTime(), id);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    redis.opsForZSet().add(DUE, Long.toString(id), deadline);
                } catch (RuntimeException ex) {
                    log.warn("订单 {} 到期索引未写入，等待数据库扫描", id, ex);
                }
            }
        });
    }

    @lombok.Value
    static class Payment {
        long id, user, voucher;
        String status;
        Instant expiry;
        boolean returned;
    }

    public Result change(long id, long user, boolean pay) {
        String target = pay ? "PAID" : "CANCELLED";
        Payment row = transition(id, user, target);
        if (row == null) return Result.fail("订单不存在或不支持支付操作");
        boolean returned = project(row);
        if (!target.equals(row.status)) {
            if ("CLOSED".equals(row.status)) return Result.fail("订单已超时关闭");
            return Result.fail("PAID".equals(row.status) ? "订单已支付" : "订单已取消");
        }
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("id", Long.toString(id));
        result.put("paymentStatus", row.status);
        result.put("expiresAt", row.expiry.toString());
        result.put("stockReturned", returned);
        return Result.ok(result);
    }

    @lombok.Value
    private static class Transition {
        Payment payment;
        boolean changed;
    }

    private void record(long id, OrderJournal.Event event) {
        try {
            journal.record(Long.toString(id), event, null, "");
        } catch (RuntimeException ex) {
            log.warn("订单 {} 的 {} 事件未能入队", id, event, ex);
        }
    }

    private Payment transition(long id, Long user, String target) {
        Transition result = tx.execute(transaction -> {
            String sql = "SELECT user_id,voucher_id,status,expires_at,stock_returned FROM tb_order_payment " +
                    "WHERE order_id=?" + (user == null ? "" : " AND user_id=?") + " FOR UPDATE";
            Object[] args = user == null ? new Object[]{id} : new Object[]{id,user};
            List<Payment> rows = db.query(sql, args, (rs,n) -> new Payment(id, rs.getLong(1), rs.getLong(2),
                    rs.getString(3), rs.getTimestamp(4).toInstant(), rs.getBoolean(5)));
            if (rows.isEmpty()) return null;
            Payment row = rows.get(0);
            if (!"UNPAID".equals(row.status)) return new Transition(row, false);
            // Compare the database clock after obtaining the lock; a blocked payment cannot beat expiry.
            int changed = 0;
            String next = target;
            if (user != null) {
                changed = db.update("UPDATE tb_order_payment SET status=? WHERE order_id=? AND user_id=? " +
                        "AND status='UNPAID' AND expires_at>CURRENT_TIMESTAMP(3)", target, id, user);
            }
            if (changed == 0) {
                next = "CLOSED";
                changed = db.update("UPDATE tb_order_payment SET status='CLOSED' WHERE order_id=? " +
                        "AND status='UNPAID' AND expires_at<=CURRENT_TIMESTAMP(3)", id);
            }
            if (changed == 0) return new Transition(row, false);
            if (!"PAID".equals(next) && db.update("UPDATE tb_seckill_voucher SET stock=stock+1 " +
                    "WHERE voucher_id=?", row.voucher) != 1) throw new IllegalStateException("库存回补失败");
            return new Transition(new Payment(id, row.user, row.voucher, next, row.expiry, false), true);
        });
        // The transaction has committed. Repeated actions and scheduler retries only read the existing state.
        if (result == null) return null;
        if (result.changed) record(id, OrderJournal.Event.valueOf(result.payment.status));
        return result.payment;
    }

    // Only after MySQL commit. A lost Redis reply or a failed DB acknowledgement is safe to retry.
    private boolean project(Payment row) {
        if ("UNPAID".equals(row.status)) return false;
        try {
            redis.opsForZSet().remove(DUE, Long.toString(row.id));
            if ("PAID".equals(row.status) || row.returned) return row.returned;
            Long ack = redis.execute(RELEASE, Arrays.asList("np:seckill:stock:" + row.voucher,
                    "np:seckill:buyers:" + row.voucher, "np:seckill:reservation:" + row.id),
                    Long.toString(row.user), Long.toString(row.id), Long.toString(row.voucher));
            if (Long.valueOf(1L).equals(ack)) {
                int confirmed = db.update("UPDATE tb_order_payment SET stock_returned=TRUE WHERE order_id=? " +
                        "AND status IN ('CANCELLED','CLOSED') AND stock_returned=FALSE", row.id);
                if (confirmed == 1) record(row.id, OrderJournal.Event.STOCK_RETURNED);
                return true;
            }
            log.warn("订单 {} 预扣记录尚未就绪，稍后重试", row.id);
        } catch (RuntimeException ex) {
            log.warn("订单 {} 库存回补待重试", row.id, ex);
        }
        return false;
    }

    @Scheduled(fixedDelay = 1000)
    public void closeDue() {
        Set<String> ids = redis.opsForZSet().rangeByScore(DUE, 0, System.currentTimeMillis(), 0, 50);
        if (ids != null) for (String id : ids) reconcile(Long.parseLong(id));
    }

    @Scheduled(fixedDelay = 5000)
    public void repair() {
        List<Long> ids = db.queryForList("SELECT order_id FROM tb_order_payment WHERE status='UNPAID' " +
                "AND expires_at<=CURRENT_TIMESTAMP(3) ORDER BY expires_at LIMIT 50", Long.class);
        ids.addAll(db.queryForList("SELECT order_id FROM tb_order_payment WHERE status IN ('CANCELLED','CLOSED') " +
                "AND stock_returned=FALSE ORDER BY updated_at LIMIT 50", Long.class));
        for (Long id : ids) reconcile(id);
    }

    private void reconcile(long id) {
        try {
            Payment row = transition(id, null, "CLOSED");
            if (row == null) redis.opsForZSet().remove(DUE, Long.toString(id));
            else if (!project(row) && ("CLOSED".equals(row.status) || "CANCELLED".equals(row.status))) {
                db.update("UPDATE tb_order_payment SET updated_at=CURRENT_TIMESTAMP(3) " +
                        "WHERE order_id=? AND stock_returned=FALSE", id);
            }
        } catch (RuntimeException ex) {
            log.warn("订单 {} 关单或回补异常，等待重试", id, ex);
        }
    }
}
