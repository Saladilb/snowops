package com.snowops.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.snowops.common.DomainException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Pattern;

@Service
public class IdempotencyService {
    private static final Pattern KEY_PATTERN = Pattern.compile("[A-Za-z0-9._:-]{8,120}");
    private final ObjectMapper objectMapper;
    private final IdempotencyCipher cipher;

    @PersistenceContext
    private EntityManager entityManager;

    public IdempotencyService(ObjectMapper objectMapper, IdempotencyCipher cipher) {
        this.objectMapper = objectMapper;
        this.cipher = cipher;
    }

    @Transactional
    public <T> T execute(String actor, String operation, String key, Object request,
                         Class<T> responseType, Supplier<T> action) {
        String normalizedActor = actor == null || actor.isBlank() ? "unknown" : actor.trim();
        String normalizedKey = requireKey(key);
        String requestHash = sha256(serialize(request));
        Instant now = Instant.now();

        entityManager.createNativeQuery("""
                DELETE FROM api_idempotency_keys
                WHERE actor = :actor AND operation_name = :operation AND idempotency_key = :key
                  AND expires_at <= :now
                """).setParameter("actor", normalizedActor).setParameter("operation", operation)
            .setParameter("key", normalizedKey).setParameter("now", now).executeUpdate();

        // Bound cleanup work per command so expired receipts cannot grow forever or cause long pauses.
        entityManager.createNativeQuery("""
                WITH expired AS (
                    SELECT ctid
                    FROM api_idempotency_keys
                    WHERE expires_at <= :now
                    ORDER BY expires_at
                    LIMIT 500
                )
                DELETE FROM api_idempotency_keys target
                USING expired
                WHERE target.ctid = expired.ctid
                """).setParameter("now", now).executeUpdate();

        int inserted = entityManager.createNativeQuery("""
                INSERT INTO api_idempotency_keys(actor, operation_name, idempotency_key, request_sha256,
                                                 status, created_at, expires_at)
                VALUES (:actor, :operation, :key, :requestHash, 'PENDING', :now, :expiresAt)
                ON CONFLICT DO NOTHING
                """).setParameter("actor", normalizedActor).setParameter("operation", operation)
            .setParameter("key", normalizedKey).setParameter("requestHash", requestHash)
            .setParameter("now", now).setParameter("expiresAt", now.plus(24, ChronoUnit.HOURS))
            .executeUpdate();

        if (inserted == 0) {
            @SuppressWarnings("unchecked")
            List<Object[]> rows = entityManager.createNativeQuery("""
                    SELECT request_sha256, status, response_ciphertext
                    FROM api_idempotency_keys
                    WHERE actor = :actor AND operation_name = :operation AND idempotency_key = :key
                    """).setParameter("actor", normalizedActor).setParameter("operation", operation)
                .setParameter("key", normalizedKey).getResultList();
            if (rows.isEmpty()) {
                throw DomainException.conflict("IDEMPOTENCY_RETRY_REQUIRED",
                    "Не удалось подтвердить повтор команды. Повторите запрос с тем же ключом.");
            }
            Object[] row = rows.get(0);
            if (!requestHash.equals(row[0])) {
                throw DomainException.conflict("IDEMPOTENCY_KEY_REUSED",
                    "Этот Idempotency-Key уже использован для другого содержимого запроса.");
            }
            if (!"COMPLETED".equals(row[1]) || row[2] == null) {
                throw DomainException.conflict("IDEMPOTENCY_REQUEST_IN_PROGRESS",
                    "Команда с таким Idempotency-Key ещё выполняется. Повторите запрос позже с тем же ключом.");
            }
            return deserialize(cipher.decrypt(row[2].toString()), responseType);
        }

        T result = action.get();
        String responseCiphertext = cipher.encrypt(serialize(result));
        int updated = entityManager.createNativeQuery("""
                UPDATE api_idempotency_keys
                SET status = 'COMPLETED', response_ciphertext = :responseCiphertext, completed_at = :completedAt
                WHERE actor = :actor AND operation_name = :operation AND idempotency_key = :key
                  AND request_sha256 = :requestHash AND status = 'PENDING'
                """).setParameter("responseCiphertext", responseCiphertext).setParameter("completedAt", Instant.now())
            .setParameter("actor", normalizedActor).setParameter("operation", operation)
            .setParameter("key", normalizedKey).setParameter("requestHash", requestHash).executeUpdate();
        if (updated != 1) {
            throw DomainException.conflict("IDEMPOTENCY_RECEIPT_LOST",
                "Результат команды не удалось зафиксировать безопасно; транзакция отменена.");
        }
        return result;
    }

    @Transactional
    public void executeVoid(String actor, String operation, String key, Object request, Runnable action) {
        execute(actor, operation, key, request, Boolean.class, () -> {
            action.run();
            return Boolean.TRUE;
        });
    }

    private String requireKey(String key) {
        if (key == null || !KEY_PATTERN.matcher(key.trim()).matches()) {
            throw DomainException.badRequest("IDEMPOTENCY_KEY_REQUIRED",
                "Передайте заголовок Idempotency-Key длиной 8–120 символов: буквы, цифры, точка, дефис, подчёркивание или двоеточие.");
        }
        return key.trim();
    }

    private byte[] serialize(Object value) {
        try {
            return objectMapper.writeValueAsBytes(value);
        } catch (JsonProcessingException exception) {
            throw DomainException.internal("IDEMPOTENCY_SERIALIZATION_FAILED",
                "Не удалось подготовить безопасный отпечаток команды.", exception);
        }
    }

    private <T> T deserialize(byte[] value, Class<T> responseType) {
        try {
            return objectMapper.readValue(value, responseType);
        } catch (JsonProcessingException exception) {
            throw DomainException.internal("IDEMPOTENCY_REPLAY_FAILED",
                "Сохранённый результат команды повреждён.", exception);
        }
    }

    private String sha256(byte[] value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }
}
