package com.snowops.service;

import com.snowops.common.DomainEnums.StorageObjectStatus;
import com.snowops.data.MediaStorageObjectRepository;
import com.snowops.data.MediaStorageObjectRepository.StorageWork;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MediaStorageFinalizerTest {
    @Test
    void oneFailedObjectDoesNotBlockTheRestOfTheReconciliationBatch() {
        MediaStorageObjectRepository objects = mock(MediaStorageObjectRepository.class);
        MediaStorageService storage = mock(MediaStorageService.class);
        PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any(TransactionDefinition.class)))
            .thenAnswer(invocation -> new SimpleTransactionStatus());

        StorageWork first = new StorageWork(UUID.randomUUID(), "first.jpg", "LOCAL", StorageObjectStatus.STAGING, 1, "a".repeat(64), 10L);
        StorageWork second = new StorageWork(UUID.randomUUID(), "second.jpg", "LOCAL", StorageObjectStatus.STAGING, 1, "a".repeat(64), 10L);
        when(objects.claimNext(eq(StorageObjectStatus.STAGING), anyString(), any(Instant.class)))
            .thenReturn(Optional.of(first), Optional.of(second), Optional.empty());
        when(objects.claimNext(eq(StorageObjectStatus.DELETE_PENDING), anyString(), any(Instant.class)))
            .thenReturn(Optional.empty());
        doThrow(new IllegalStateException("temporary storage failure"))
            .when(storage).finalizeStaged("first.jpg", "LOCAL", 10L, "a".repeat(64));
        when(objects.complete(eq(second), anyString(), any(Instant.class))).thenReturn(true);
        when(objects.stagingKeys()).thenReturn(java.util.Set.of());

        MediaStorageFinalizer finalizer = new MediaStorageFinalizer(objects, storage, transactions, 10, 120);
        finalizer.reconcile();

        verify(storage).finalizeStaged("first.jpg", "LOCAL", 10L, "a".repeat(64));
        verify(storage).finalizeStaged("second.jpg", "LOCAL", 10L, "a".repeat(64));
        verify(objects).fail(eq(first), anyString(), anyString(), any(Instant.class));
        verify(objects).complete(eq(second), anyString(), any(Instant.class));
        verify(objects, times(3)).claimNext(eq(StorageObjectStatus.STAGING), anyString(), any(Instant.class));
    }
}
