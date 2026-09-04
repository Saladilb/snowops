package com.snowops.common;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Resolves client IP only through an explicitly configured trusted proxy chain. */
@Component
public class ClientAddressResolver {
    private final boolean trustForwardedFor;
    private final List<Network> trustedProxies;

    public ClientAddressResolver(
        @Value("${snowops.security.trust-forwarded-for:false}") boolean trustForwardedFor,
        @Value("${snowops.security.trusted-proxies:}") String trustedProxyRanges) {
        this.trustForwardedFor = trustForwardedFor;
        this.trustedProxies = Arrays.stream(trustedProxyRanges.split(","))
            .map(String::trim).filter(value -> !value.isBlank()).map(Network::parse).toList();
    }

    public String resolve(HttpServletRequest request) {
        String remote = normalize(request.getRemoteAddr());
        if (!trustForwardedFor || trustedProxies.isEmpty() || !isTrusted(remote)) return remote;

        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            List<String> chain = new ArrayList<>();
            for (String part : forwarded.split(",")) {
                String address = normalize(part);
                if (!"unknown".equals(address)) chain.add(address);
            }
            chain.add(remote);
            int index = chain.size() - 1;
            while (index > 0 && isTrusted(chain.get(index))) index--;
            return chain.get(index);
        }
        String realIp = normalize(request.getHeader("X-Real-IP"));
        return "unknown".equals(realIp) ? remote : realIp;
    }

    private boolean isTrusted(String value) {
        return trustedProxies.stream().anyMatch(network -> network.contains(value));
    }

    private String normalize(String value) {
        if (value == null || value.isBlank()) return "unknown";
        String result = value.trim();
        if (result.startsWith("[") && result.contains("]")) result = result.substring(1, result.indexOf(']'));
        int colon = result.lastIndexOf(':');
        if (colon > 0 && result.indexOf(':') == colon && result.substring(colon + 1).matches("\\d+")) {
            result = result.substring(0, colon);
        }
        return result.length() > 64 ? result.substring(0, 64) : result;
    }

    private record Network(byte[] address, int prefixBits) {
        static Network parse(String value) {
            String[] parts = value.split("/", 2);
            try {
                if (!parts[0].matches("[0-9a-fA-F:.]+")) throw new IllegalArgumentException("Not an IP literal");
                byte[] address = InetAddress.getByName(parts[0]).getAddress();
                int bits = parts.length == 2 ? Integer.parseInt(parts[1]) : address.length * 8;
                if (bits < 0 || bits > address.length * 8) throw new IllegalArgumentException("Invalid prefix");
                return new Network(address, bits);
            } catch (UnknownHostException | IllegalArgumentException exception) {
                throw new IllegalArgumentException("Invalid snowops.security.trusted-proxies entry: " + value, exception);
            }
        }

        boolean contains(String candidate) {
            try {
                if (candidate == null || !candidate.matches("[0-9a-fA-F:.]+")) return false;
                byte[] other = InetAddress.getByName(candidate).getAddress();
                if (other.length != address.length) return false;
                int fullBytes = prefixBits / 8;
                int remainder = prefixBits % 8;
                for (int index = 0; index < fullBytes; index++) {
                    if (address[index] != other[index]) return false;
                }
                if (remainder == 0) return true;
                int mask = 0xff << (8 - remainder);
                return (address[fullBytes] & mask) == (other[fullBytes] & mask);
            } catch (UnknownHostException exception) {
                return false;
            }
        }
    }
}
