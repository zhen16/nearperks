package com.nearperks.order;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class OrderTransaction {
    private final JdbcTemplate db;
    @javax.annotation.Resource
    private PaymentService payments;

    public OrderTransaction(JdbcTemplate db) {
        this.db = db;
    }

    public String status(long id, long user) {
        List<String> rows = db.queryForList(
                "SELECT status FROM tb_order_result WHERE order_id=? AND user_id=?", String.class, id, user);
        return rows.isEmpty() ? null : rows.get(0);
    }

    @Transactional
    public String settle(Reservation r) {
        long id = r.getOrderId(), user = r.getUserId(), voucher = r.getVoucherId();
        // 同一订单的并发消费在主键上串行。PENDING 只存在于本事务内部。
        db.update("INSERT INTO tb_order_result(order_id,user_id,voucher_id,status) VALUES(?,?,?,'PENDING') " +
                "ON DUPLICATE KEY UPDATE order_id=order_id", id, user, voucher);
        String state = db.queryForObject("SELECT status FROM tb_order_result " +
                "WHERE order_id=? AND user_id=? AND voucher_id=? FOR UPDATE", String.class, id, user, voucher);
        if (!"PENDING".equals(state)) return state;

        // 先锁库存行，再检查同一用户的其他订单。异常交给事务回滚和后续重投。
        List<Integer> stocks = db.queryForList("SELECT stock FROM tb_seckill_voucher " +
                "WHERE voucher_id=? FOR UPDATE", Integer.class, voucher);
        List<Long> existing = db.queryForList("SELECT id FROM tb_voucher_order " +
                "WHERE user_id=? AND voucher_id=? FOR UPDATE", Long.class, user, voucher);
        if (!existing.isEmpty()) {
            state = existing.get(0) == id ? "SUCCESS" : "FAILED";
        } else if (stocks.isEmpty() || db.update("UPDATE tb_seckill_voucher SET stock=stock-1 " +
                "WHERE voucher_id=? AND stock>0", voucher) == 0) {
            state = "FAILED";
        } else {
            requireOne(db.update("INSERT INTO tb_voucher_order(id,user_id,voucher_id) VALUES(?,?,?)",
                    id, user, voucher));
            payments.open(id, user, voucher);
            state = "SUCCESS";
        }
        requireOne(db.update("UPDATE tb_order_result SET status=? WHERE order_id=? AND status='PENDING'",
                state, id));
        return state;
    }

    private void requireOne(int count) {
        if (count != 1) throw new IllegalStateException("订单写入行数异常");
    }
}
