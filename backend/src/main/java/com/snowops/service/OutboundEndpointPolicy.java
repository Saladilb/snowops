package com.snowops.service;

import com.snowops.common.DomainException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;

@Component
public class OutboundEndpointPolicy {
    private final boolean allowHttp;

    public OutboundEndpointPolicy(@Value("${snowops.notifications.webhook.allow-http:false}") boolean allowHttp) {
        this.allowHttp = allowHttp;
    }

    public URI requireAllowedWebhook(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw DomainException.badRequest("WEBHOOK_URL_REQUIRED", "Укажите адрес webhook.");
        }
        final URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (IllegalArgumentException exception) {
            throw DomainException.badRequest("WEBHOOK_URL_INVALID", "Адрес webhook имеет неверный формат.");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!("https".equals(scheme) || (allowHttp && "http".equals(scheme)))) {
            throw DomainException.badRequest("WEBHOOK_SCHEME_FORBIDDEN",
                allowHttp ? "Webhook должен использовать HTTP или HTTPS." : "Webhook должен использовать HTTPS.");
        }
        if (uri.getUserInfo() != null || uri.getFragment() != null || uri.getHost() == null || uri.getHost().isBlank()) {
            throw DomainException.badRequest("WEBHOOK_URL_INVALID",
                "Webhook не должен содержать логин, пароль или fragment и обязан иметь корректный host.");
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        if (host.equals("localhost") || host.endsWith(".localhost") || host.endsWith(".local")
            || host.equals("metadata.google.internal") || host.equals("169.254.169.254")) {
            throw DomainException.badRequest("WEBHOOK_HOST_FORBIDDEN", "Адрес webhook указывает на внутренний ресурс.");
        }
        try {
            InetAddress[] addresses = InetAddress.getAllByName(host);
            if (addresses.length == 0) throw new UnknownHostException(host);
            for (InetAddress address : addresses) {
                if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                    || address.isSiteLocalAddress() || address.isMulticastAddress()) {
                    throw DomainException.badRequest("WEBHOOK_HOST_FORBIDDEN",
                        "Адрес webhook разрешается во внутреннюю или служебную сеть.");
                }
            }
        } catch (UnknownHostException exception) {
            throw DomainException.badRequest("WEBHOOK_HOST_UNRESOLVED", "Не удалось разрешить host webhook.");
        }
        return uri.normalize();
    }
}
