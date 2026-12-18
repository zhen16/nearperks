package com.nearperks.order;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;

/** The audit index is independent of Kafka acknowledgement and the delivery lease. */
@Service
@Slf4j
public class OrderRecovery {
    static final String ALERTS = "np:seckill:alerts";
    private static final String DUE = "np:seckill:due";
    private static final String RECORD = "np:seckill:reservation:";
    private final OrderRedis orders;
    private final StringRedisTemplate redis;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private static final DefaultRedisScript<Long> DEFER = new DefaultRedisScript<>(
        "return redis.call('ZADD',KEYS[1],'XX',ARGV[1],ARGV[2])",Long.class);
    private static final DefaultRedisScript<Long> RESTORE = new DefaultRedisScript<>(
        "if redis.call('HGET',KEYS[1],'status')~='PENDING' then return 0 end; " +
        "return redis.call('ZADD',KEYS[2],'NX',redis.call('TIME')[1],ARGV[1])",Long.class);
    private static final DefaultRedisScript<Long> CLEAN = new DefaultRedisScript<>(
        "if redis.call('HGET',KEYS[1],'status')~=ARGV[2] then return 0 end; " +
        "for i=2,#KEYS do redis.call('ZREM',KEYS[i],ARGV[1]) end; return 1",Long.class);

    public OrderRecovery(OrderRedis orders, StringRedisTemplate redis, JdbcTemplate db,
                         PlatformTransactionManager manager) {
        this.orders=orders;
        this.redis=redis;
        this.db=db;
        this.tx=new TransactionTemplate(manager);
    }

    @Scheduled(fixedDelay=5000)
    public void sweep() {
        long now=System.currentTimeMillis()/1000;
        Set<String> ids=redis.opsForZSet().rangeByScore(OrderRedis.AUDIT,0,now,0,100);
        if (ids==null) return;
        for (String id : ids) {
            // Move only existing entries, so a concurrent finish cannot resurrect a task.
            redis.execute(DEFER,
                Collections.singletonList(OrderRedis.AUDIT),Long.toString(now+30),id);
            check(id);
        }
    }

    String check(String id) {
        try {
            long number=Long.parseLong(id);
            Reservation r=orders.find(number);
            if (r==null) return alert(id,"缺少预扣记录");
            String state=r.getStatus();
            if ("PENDING".equals(state)) {
                List<String> rows=db.queryForList("SELECT status FROM tb_order_result WHERE order_id=? AND user_id=? AND voucher_id=?",
                        String.class,number,r.getUserId(),r.getVoucherId());
                if (!rows.isEmpty()) state=rows.get(0);
                else {
                    List<Object> values=redis.opsForHash().multiGet(RECORD+id,Arrays.<Object>asList("attempts","lastAttempt"));
                    int count=values.get(0)==null?0:Integer.parseInt(values.get(0).toString());
                    long last=values.get(1)==null?0:Long.parseLong(values.get(1).toString());
                    if (count<5 || System.currentTimeMillis()/1000-last<30) {
                        redis.execute(RESTORE,Arrays.asList(RECORD+id,DUE),id);
                        return "PENDING";
                    }
                    state=seal(r);
                }
                if (!"SUCCESS".equals(state) && !"FAILED".equals(state)) return alert(id,"数据库状态异常");
                orders.finish(r,state);
                orders.event(id, OrderJournal.Event.RECONCILED," · "+state);
            }
            if (!"SUCCESS".equals(state) && !"FAILED".equals(state)) return alert(id,"预扣状态异常");
            redis.execute(CLEAN,Arrays.asList(RECORD+id,DUE,OrderRedis.AUDIT,ALERTS),id,state);
            return state;
        } catch (RuntimeException e) {
            log.warn("订单 {} 对账暂未完成",id,e);
            return alert(id,"待核对");
        }
    }

    // Compete on the very same primary key as OrderTransaction.settle. Never
    // credit Redis if commit is uncertain or an earlier consumer already won.
    private String seal(Reservation r) {
        return tx.execute(status -> {
            long id=r.getOrderId(), u=r.getUserId(), v=r.getVoucherId();
            db.update("INSERT INTO tb_order_result(order_id,user_id,voucher_id,status) VALUES(?,?,?,'FAILED') "+
                    "ON DUPLICATE KEY UPDATE order_id=order_id",id,u,v);
            String state=db.queryForObject("SELECT status FROM tb_order_result WHERE order_id=? AND user_id=? "+
                    "AND voucher_id=? FOR UPDATE",String.class,id,u,v);
            if ("FAILED".equals(state) && !db.queryForList(
                    "SELECT id FROM tb_voucher_order WHERE id=? FOR UPDATE",Long.class,id).isEmpty())
                throw new IllegalStateException("订单存在，禁止回补");
            return state;
        });
    }

    private String alert(String id,String reason) {
        log.warn("需人工核对订单 {}：{}",id,reason);
        redis.opsForZSet().add(ALERTS,id,System.currentTimeMillis());
        return "REVIEW";
    }
}
