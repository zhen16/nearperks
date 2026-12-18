package com.nearperks.order;

import com.nearperks.dto.UserDTO;
import com.nearperks.utils.UserHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.util.concurrent.SettableListenableFuture;

import java.util.Collections;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.nearperks.order.OrderJournal.Event.*;

@SuppressWarnings("unchecked")
class OrderHistoryTest {
    private final JdbcTemplate db = mock(JdbcTemplate.class);
    private final OrderRedis redis = mock(OrderRedis.class);
    private final OrderJournal journal = mock(OrderJournal.class);
    private final OrderHistoryController history = new OrderHistoryController(db, redis, journal);
    private final OrderTransaction tx = mock(OrderTransaction.class);
    private final KafkaTemplate<String,String> kafka = mock(KafkaTemplate.class);
    private final OrderDelivery delivery = new OrderDelivery(redis, kafka, tx);

    @AfterEach
    void logout() { UserHolder.removeUser(); }

    @Test
    void anonymousCannotListOrInspectOrders() {
        assertFalse(history.list().getSuccess());
        assertFalse(history.detail(42L).getSuccess());
        verifyNoInteractions(db, redis, journal);
    }

    @Test
    void foreignReservationNeverLoadsJournal() {
        UserDTO user = new UserDTO();
        user.setId(7L);
        UserHolder.saveUser(user);
        when(redis.find(42L)).thenReturn(new Reservation(42L, 9L, 101L, "PENDING"));
        assertFalse(history.detail(42L).getSuccess());
        verifyNoInteractions(journal);
    }

    @Test
    void pendingOrderUsesRealReservationTimeAndStringId() {
        UserDTO user = new UserDTO();
        user.setId(7L);
        UserHolder.saveUser(user);
        long id = 9007199254740993L;
        when(redis.find(id)).thenReturn(new Reservation(id, 7L, 101L, "PENDING"));
        when(journal.events(String.valueOf(id))).thenReturn(
                Collections.singletonList(OrderJournal.decode("0|RESERVED|")));
        Map<String,Object> row = (Map<String,Object>) history.detail(id).getData();
        assertEquals("9007199254740993", row.get("id"));
        assertEquals("1970-01-01 08:00:00.000", row.get("createdAt"));
        assertEquals("PENDING", row.get("status"));
    }

    @Test
    void brokerAckRequiresSuccessfulCallback() {
        SettableListenableFuture<SendResult<String,String>> future = new SettableListenableFuture<>();
        when(redis.claim()).thenReturn(Collections.singletonList("42"));
        when(kafka.send("nearperks-orders", "42", "42")).thenReturn(future);
        delivery.publish();
        verify(redis, never()).event(eq("42"), eq(KAFKA_ACK), anyString());
        future.setException(new IllegalStateException());
        verify(redis).event("42", DELIVERY_ERROR, "");
        verify(redis, never()).event(eq("42"), eq(KAFKA_ACK), anyString());
    }

    @Test
    void failedSettlementNeverClaimsCommittedOrFinalized() {
        Reservation r = new Reservation(42L, 7L, 101L, "PENDING");
        when(redis.find(42L)).thenReturn(r);
        when(tx.settle(r)).thenThrow(new IllegalStateException());
        assertThrows(IllegalStateException.class, () -> delivery.consume("42"));
        verify(redis).event("42", CONSUMED, "");
        verify(redis, never()).event(eq("42"), eq(DB_COMMITTED), anyString());
        verify(redis, never()).event(eq("42"), eq(FINALIZED), anyString());
    }
}
