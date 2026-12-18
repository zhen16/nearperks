package com.nearperks.order;

import com.nearperks.dto.Result;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import java.time.Instant;
import java.util.Collections;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SuppressWarnings("unchecked")
class PaymentServiceTest {
    private final JdbcTemplate db = mock(JdbcTemplate.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final TransactionStatus tx = mock(TransactionStatus.class);
    private final PaymentService payments = new PaymentService(db, manager, redis, 900);

    private void given(String status, boolean returned) {
        when(manager.getTransaction(any())).thenReturn(tx);
        when(redis.opsForZSet()).thenReturn(mock(ZSetOperations.class));
        PaymentService.Payment row = new PaymentService.Payment(42L,7L,101L,status,Instant.EPOCH,returned);
        doReturn(Collections.singletonList(row)).when(db)
                .query(startsWith("SELECT user_id"), any(Object[].class), any(RowMapper.class));
    }

    @Test
    void cancelledCannotBePaidOrCreditedTwice() {
        given("CANCELLED",true);
        Result repeat = payments.change(42,7,false);
        assertTrue(repeat.getSuccess());
        assertEquals(true, ((Map<?,?>)repeat.getData()).get("stockReturned"));
        assertFalse(payments.change(42,7,true).getSuccess());
        verify(db,never()).update(startsWith("UPDATE tb_seckill_voucher"), eq(101L));
    }

    @Test
    void paidCannotBeCancelled() {
        given("PAID",false);
        assertFalse(payments.change(42,7,false).getSuccess());
        assertTrue(payments.change(42,7,true).getSuccess());
        verify(db,never()).update(startsWith("UPDATE tb_seckill_voucher"), eq(101L));
    }

    @Test
    void expiredPaymentClosesAndRestoresStock() {
        given("UNPAID",false);
        when(db.update(startsWith("UPDATE tb_order_payment SET status='CLOSED'"), eq(42L))).thenReturn(1);
        when(db.update(startsWith("UPDATE tb_seckill_voucher"), eq(101L))).thenReturn(1);
        assertFalse(payments.change(42,7,true).getSuccess());
        verify(db).update(startsWith("UPDATE tb_seckill_voucher"), eq(101L));
        verify(manager).commit(tx);
    }

    @Test
    void missingStockRollsBackAndSkipsRedis() {
        given("UNPAID",false);
        when(db.update(startsWith("UPDATE tb_order_payment SET status=?"),eq("CANCELLED"),eq(42L),eq(7L))).thenReturn(1);
        assertThrows(IllegalStateException.class, () -> payments.change(42,7,false));
        verify(manager).rollback(tx);
        verifyNoInteractions(redis);
    }
}
