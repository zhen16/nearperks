package com.nearperks;

import com.nearperks.controller.DemoController;
import com.nearperks.dto.UserDTO;
import com.nearperks.utils.CacheClient;
import com.nearperks.utils.UserHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collections;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SuppressWarnings("unchecked")
class DemoControllerTest {
    private final JdbcTemplate db = mock(JdbcTemplate.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final DemoController demo = new DemoController(redis);

    DemoControllerTest() {
        ReflectionTestUtils.setField(demo, "db", db);
        UserDTO user = new UserDTO();
        user.setId(7L);
        UserHolder.saveUser(user);
    }

    @AfterEach
    void clear() { UserHolder.removeUser(); }

    @Test
    void unknownOrderDoesNotReadPayment() {
        assertFalse(demo.receipt(42L).getSuccess());
        verify(db).queryForList(startsWith("SELECT voucher_id"), eq(Long.class), eq(42L), eq(7L));
        verifyNoMoreInteractions(db);
    }

    @Test
    void legacyReceiptDoesNotInventPayment() {
        when(db.queryForList(startsWith("SELECT voucher_id"),eq(Long.class),eq(42L),eq(7L)))
                .thenReturn(Collections.singletonList(101L));
        Map<?,?> data = (Map<?,?>)demo.receipt(42L).getData();
        assertEquals("101", data.get("voucherId"));
        assertNull(data.get("paymentStatus"));
        assertNull(data.get("expiresAt"));
        assertEquals(false, data.get("stockReturned"));
    }

    @Test
    void receiptReadsOwnedPaymentAndUtcExpiry() throws Exception {
        when(db.queryForList(startsWith("SELECT voucher_id"),eq(Long.class),eq(42L),eq(7L)))
                .thenReturn(Collections.singletonList(101L));
        ResultSet row = mock(ResultSet.class);
        when(row.getString(1)).thenReturn("CANCELLED");
        when(row.getTimestamp(2)).thenReturn(Timestamp.from(Instant.EPOCH));
        when(row.getBoolean(3)).thenReturn(true);
        doAnswer(invocation -> {
            RowCallbackHandler reader = invocation.getArgument(1);
            reader.processRow(row);
            return null;
        }).when(db).query(startsWith("SELECT status,expires_at"),any(RowCallbackHandler.class),
                eq(42L),eq(7L),eq(101L));
        Map<?,?> data = (Map<?,?>)demo.receipt(42L).getData();
        assertEquals("CANCELLED", data.get("paymentStatus"));
        assertEquals("1970-01-01T00:00:00Z", data.get("expiresAt"));
        assertEquals(true, data.get("stockReturned"));
    }

    @Test
    void unpaidAndInFlightAreIndependent() {
        ReflectionTestUtils.setField(demo, "cache", mock(CacheClient.class));
        ReflectionTestUtils.setField(demo, "registry", mock(KafkaListenerEndpointRegistry.class));
        ZSetOperations<String,String> zset = mock(ZSetOperations.class);
        when(redis.opsForZSet()).thenReturn(zset);
        when(zset.size("np:seckill:due")).thenReturn(0L);
        when(db.queryForObject(contains("status='UNPAID'"),eq(Long.class))).thenReturn(3L);
        Map<?,?> data = (Map<?,?>)demo.status().getData();
        assertEquals(0L, data.get("pending"));
        assertEquals(3L, data.get("unpaid"));
    }
}
