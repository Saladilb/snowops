package com.snowops.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.snowops.common.DomainEnums.NotificationChannel;
import com.snowops.data.NotificationOutboxRepository;
import com.snowops.data.NotificationOutboxRepository.Delivery;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Service
public class NotificationDispatcher {
    private static final Logger log = LoggerFactory.getLogger(NotificationDispatcher.class);
    private final NotificationOutboxRepository outbox;
    private final ObjectMapper mapper;
    private final HttpClient client;
    private final String telegramBotToken;
    private final SensitiveDataCipher cipher;
    private final OutboundEndpointPolicy endpointPolicy;
    private final int maxAttempts;
    private final long claimLeaseSeconds;
    private final int dispatchBatchSize;
    private final String workerId = "notification-" + UUID.randomUUID();
    private final TransactionTemplate transactions;
    private final SnowOpsTime time;

    public NotificationDispatcher(NotificationOutboxRepository outbox, ObjectMapper mapper,
                                  PlatformTransactionManager transactionManager,
                                  SensitiveDataCipher cipher,
                                  OutboundEndpointPolicy endpointPolicy,
                                  SnowOpsTime time,
                                  @Value("${snowops.notifications.telegram.bot-token:}") String telegramBotToken,
                                  @Value("${snowops.notifications.max-attempts:8}") int maxAttempts,
                                  @Value("${snowops.notifications.claim-lease-seconds:120}") long claimLeaseSeconds,
                                  @Value("${snowops.notifications.dispatch-batch-size:50}") int dispatchBatchSize) {
        this.outbox = outbox;
        this.mapper = mapper;
        this.cipher = cipher;
        this.endpointPolicy = endpointPolicy;
        this.time = time;
        this.telegramBotToken = telegramBotToken == null ? "" : telegramBotToken.trim();
        this.maxAttempts = Math.max(1, maxAttempts);
        this.claimLeaseSeconds = Math.max(60, claimLeaseSeconds);
        this.dispatchBatchSize = Math.max(1, Math.min(200, dispatchBatchSize));
        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER).build();
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelayString = "${snowops.notifications.dispatch-delay-ms:15000}",
        initialDelayString = "${snowops.notifications.dispatch-initial-delay-ms:30000}")
    public void dispatch() {
        for (int index = 0; index < dispatchBatchSize; index++) {
            Instant now = time.now();
            UUID id = transactions.execute(status -> {
                List<UUID> claimed = outbox.claimDue(now, 1, workerId, now.plusSeconds(claimLeaseSeconds));
                return claimed.isEmpty() ? null : claimed.get(0);
            });
            if (id == null) return;
            dispatchOne(id);
        }
    }

    private void dispatchOne(UUID id) {
        Delivery delivery = transactions.execute(status -> outbox.claimedDelivery(id, workerId, time.now()).orElse(null));
        if (delivery == null) {
            transactions.executeWithoutResult(status -> outbox.cancelStaleClaim(id, workerId, time.now()));
            return;
        }
        try {
            send(delivery);
            boolean updated = Boolean.TRUE.equals(transactions.execute(status ->
                outbox.markDelivered(id, workerId, time.now())));
            if (!updated) log.warn("Notification {} was delivered remotely but its lease was no longer owned", id);
        } catch (Exception exception) {
            String error = limit(exception.getMessage());
            transactions.executeWithoutResult(status ->
                outbox.markFailedAttempt(id, workerId, error, maxAttempts, time.now()));
            log.warn("Notification {} delivery failed: {}", id, error);
        }
    }

    private void send(Delivery item) throws Exception {
        if (item.channel() == NotificationChannel.TELEGRAM) sendTelegram(item);
        else sendWebhook(item);
    }

    private void sendTelegram(Delivery item) throws Exception {
        if (telegramBotToken.isBlank()) throw new IllegalStateException("Telegram bot token is not configured");
        JsonNode payload = mapper.readTree(item.payloadJson());
        String text = payload.path("message").asText(item.eventType());
        String destination = destination(item);
        var requestBody = mapper.createObjectNode();
        requestBody.put("chat_id", destination);
        requestBody.put("text", text);
        requestBody.put("disable_web_page_preview", payload.path("telegram").path("disableWebPagePreview").asBoolean(true));
        JsonNode actions = payload.path("telegram").path("actions");
        if (actions.isArray() && !actions.isEmpty()) {
            var keyboard = mapper.createArrayNode();
            for (JsonNode action : actions) {
                String label = action.path("text").asText("").trim();
                String url = action.path("url").asText("").trim();
                if (label.isBlank() || url.isBlank()) continue;
                var row = mapper.createArrayNode();
                var button = mapper.createObjectNode();
                button.put("text", label);
                button.put("url", url);
                row.add(button);
                keyboard.add(row);
            }
            if (!keyboard.isEmpty()) {
                var replyMarkup = mapper.createObjectNode();
                replyMarkup.set("inline_keyboard", keyboard);
                requestBody.set("reply_markup", replyMarkup);
            }
        }
        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create("https://api.telegram.org/bot" + telegramBotToken + "/sendMessage"))
            .timeout(Duration.ofSeconds(20)).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(requestBody))).build();
        requireSuccess(client.send(request, HttpResponse.BodyHandlers.discarding()));
    }

    private void sendWebhook(Delivery item) throws Exception {
        String destination = endpointPolicy.requireAllowedWebhook(destination(item)).toString();
        if (item.secretCiphertext() == null || item.secretCiphertext().isBlank()) {
            throw new IllegalStateException("Webhook delivery does not contain an individual HMAC secret");
        }
        String secret = cipher.decryptString(item.secretCiphertext());
        if (secret == null || secret.length() < 32) {
            throw new IllegalStateException("Webhook HMAC secret is missing or too short");
        }
        HttpRequest request = HttpRequest.newBuilder().uri(URI.create(destination))
            .timeout(Duration.ofSeconds(20)).header("Content-Type", "application/json")
            .header("X-SnowOps-Event", item.eventType())
            .header("X-SnowOps-Delivery", item.id().toString())
            .header("X-SnowOps-Signature", "sha256=" + hmac(item.payloadJson(), secret))
            .POST(HttpRequest.BodyPublishers.ofString(item.payloadJson())).build();
        requireSuccess(client.send(request, HttpResponse.BodyHandlers.discarding()));
    }

    private void requireSuccess(HttpResponse<?> response) {
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("Remote endpoint returned HTTP " + response.statusCode());
        }
    }

    private String destination(Delivery item) {
        if (item.destinationCiphertext() == null || item.destinationCiphertext().isBlank()) {
            throw new IllegalStateException("Notification delivery does not contain an encrypted destination snapshot");
        }
        return cipher.decryptString(item.destinationCiphertext());
    }

    private String hmac(String payload, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    }

    private String limit(String value) {
        if (value == null) return "Unknown notification error";
        return value.length() <= 2000 ? value : value.substring(0, 2000);
    }
}
