package com.snowops.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.snowops.data.NotificationOutboxRepository;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationDispatcherTest {
    @Test
    void claimsEachNotificationImmediatelyBeforeDispatch() {
        NotificationOutboxRepository outbox = mock(NotificationOutboxRepository.class);
        PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any(TransactionDefinition.class)))
            .thenAnswer(invocation -> new SimpleTransactionStatus());

        UUID id = UUID.randomUUID();
        when(outbox.claimDue(any(Instant.class), eq(1), anyString(), any(Instant.class)))
            .thenReturn(List.of(id), List.of());
        when(outbox.claimedDelivery(eq(id), anyString(), any(Instant.class)))
            .thenReturn(Optional.empty());

        NotificationDispatcher dispatcher = new NotificationDispatcher(
            outbox, new ObjectMapper(), transactions, mock(SensitiveDataCipher.class),
            mock(OutboundEndpointPolicy.class), new SnowOpsTime(), "", 8, 120, 50);

        dispatcher.dispatch();

        verify(outbox, times(2)).claimDue(any(Instant.class), eq(1), anyString(), any(Instant.class));
        verify(outbox).claimedDelivery(eq(id), anyString(), any(Instant.class));
    }
}
