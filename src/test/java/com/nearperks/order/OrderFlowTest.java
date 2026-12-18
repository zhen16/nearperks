package com.nearperks.order;

import com.nearperks.dto.UserDTO;
import com.nearperks.entity.SeckillVoucher;
import com.nearperks.activity.ActivityCache;
import com.nearperks.activity.UserRateLimiter;
import com.nearperks.service.impl.VoucherOrderServiceImpl;
import com.nearperks.utils.RedisIdWorker;
import com.nearperks.utils.UserHolder;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.util.concurrent.SettableListenableFuture;

import java.time.LocalDateTime;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SuppressWarnings("unchecked")
class OrderFlowTest {
    private final OrderRedis redis = mock(OrderRedis.class);
    private final OrderTransaction tx = mock(OrderTransaction.class);
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final OrderDelivery delivery = new OrderDelivery(redis, kafka, tx);
    private final ActivityCache vouchers = mock(ActivityCache.class);
    private final UserRateLimiter limiter = mock(UserRateLimiter.class);
    private final RedisIdWorker ids = mock(RedisIdWorker.class);
    private final VoucherOrderServiceImpl service = new VoucherOrderServiceImpl(vouchers, ids, redis, tx, limiter);
    private final Reservation pending = new Reservation(42, 7, 101, "PENDING");

    @BeforeEach
    void login() {
        UserDTO user = new UserDTO();
        user.setId(7L);
        UserHolder.saveUser(user);
    }

    @AfterEach
    void clear() {
        UserHolder.removeUser();
    }

    @Test
    void anonymousCannotReadOrReserve() {
        clear();
        assertFalse(service.queryOrder(42L).getSuccess());
        assertFalse(service.seckillVoucher(101L).getSuccess());
        verifyNoInteractions(redis, vouchers, tx, limiter);
    }

    @Test
    void rejectedRequestStopsBeforeActivityAndReservation() {
        doThrow(new UserRateLimiter.TooManyRequests()).when(limiter).check(7L);
        assertThrows(UserRateLimiter.TooManyRequests.class, () -> service.seckillVoucher(101L));
        verifyNoInteractions(vouchers, ids, redis, tx);
    }

    @Test
    void missingActivityDoesNotReserve() {
        assertFalse(service.seckillVoucher(101L).getSuccess());
        verify(limiter).check(7L);
        verifyNoInteractions(ids, redis, tx);
    }

    @Test
    void repeatedRequestReturnsOriginalStringId() {
        SeckillVoucher v = new SeckillVoucher().setVoucherId(101L)
                .setBeginTime(LocalDateTime.now()).setEndTime(LocalDateTime.now().plusDays(1));
        when(vouchers.getById(101L)).thenReturn(v);
        when(ids.nextId("order")).thenReturn(43L);
        when(redis.reserve(v, 7, 43)).thenReturn("9007199254740993");
        assertEquals("9007199254740993", service.seckillVoucher(101L).getData());
    }

    @Test
    void hidesOtherUsersOrder() {
        when(redis.find(42)).thenReturn(new Reservation(42, 9, 101, "SUCCESS"));
        assertFalse(service.queryOrder(42L).getSuccess());
        verifyNoInteractions(tx);
    }

    @Test
    void readsCommittedResultWhileRedisIsPending() {
        when(redis.find(42)).thenReturn(pending);
        when(tx.status(42, 7)).thenReturn(null, "SUCCESS");
        assertEquals(Collections.singletonMap("status", "PENDING"), service.queryOrder(42L).getData());
        assertEquals(Collections.singletonMap("status", "SUCCESS"), service.queryOrder(42L).getData());
    }

    @Test
    void sendsStringKeyAndValueAgainAfterFailure() {
        when(redis.claim()).thenReturn(Collections.singletonList("42"));
        when(kafka.send("nearperks-orders", "42", "42")).thenThrow(new IllegalStateException())
                .thenReturn(new SettableListenableFuture<SendResult<String, String>>());
        delivery.publish();
        delivery.publish();
        verify(kafka, times(2)).send("nearperks-orders", "42", "42");
        verifyNoInteractions(tx);
    }

    @Test
    void uncertainTransactionNeverTriggersCompensation() {
        when(redis.find(42)).thenReturn(pending);
        when(tx.settle(pending)).thenThrow(new IllegalStateException());
        assertThrows(IllegalStateException.class, () -> delivery.consume("42"));
        verify(redis, never()).finish(any(), anyString());
    }

    @Test
    void retriesFailedFinalizationAndSkipsTerminalRecord() {
        when(redis.find(42)).thenReturn(pending, pending, new Reservation(42, 7, 101, "FAILED"));
        when(tx.settle(pending)).thenReturn("FAILED");
        doThrow(new IllegalStateException()).doNothing().when(redis).finish(pending, "FAILED");
        assertThrows(IllegalStateException.class, () -> delivery.consume("42"));
        delivery.consume("42");
        delivery.consume("42");
        verify(tx, times(2)).settle(pending);
        verify(redis, times(2)).finish(pending, "FAILED");
    }

    @Test
    void committedOrderDoesNotDeductAgain() {
        JdbcTemplate db = mock(JdbcTemplate.class);
        when(db.queryForObject(startsWith("SELECT status"), eq(String.class), eq(42L), eq(7L), eq(101L)))
                .thenReturn("SUCCESS");
        assertEquals("SUCCESS", new OrderTransaction(db).settle(pending));
        verify(db, never()).update(startsWith("UPDATE tb_seckill_voucher"), eq(101L));
    }
}
