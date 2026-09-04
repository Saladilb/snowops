package com.snowops.common;

import org.springframework.http.HttpStatus;

public class DomainException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    public DomainException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public DomainException(HttpStatus status, String code, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }

    public static DomainException conflict(String code, String message) {
        return new DomainException(HttpStatus.CONFLICT, code, message);
    }

    public static DomainException badRequest(String code, String message) {
        return new DomainException(HttpStatus.BAD_REQUEST, code, message);
    }

    public static DomainException forbidden(String code, String message) {
        return new DomainException(HttpStatus.FORBIDDEN, code, message);
    }

    public static DomainException notFound(String code, String message) {
        return new DomainException(HttpStatus.NOT_FOUND, code, message);
    }

    public static DomainException unauthorized(String code, String message) {
        return new DomainException(HttpStatus.UNAUTHORIZED, code, message);
    }

    public static DomainException gone(String code, String message) {
        return new DomainException(HttpStatus.GONE, code, message);
    }

    public static DomainException serviceUnavailable(String code, String message) {
        return new DomainException(HttpStatus.SERVICE_UNAVAILABLE, code, message);
    }

    public static DomainException payloadTooLarge(String code, String message) {
        return new DomainException(HttpStatus.PAYLOAD_TOO_LARGE, code, message);
    }

    public static DomainException unsupportedMediaType(String code, String message) {
        return new DomainException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, code, message);
    }

    public static DomainException tooManyRequests(String code, String message) {
        return new DomainException(HttpStatus.TOO_MANY_REQUESTS, code, message);
    }

    public static DomainException internal(String code, String message) {
        return new DomainException(HttpStatus.INTERNAL_SERVER_ERROR, code, message);
    }

    public static DomainException internal(String code, String message, Throwable cause) {
        return new DomainException(HttpStatus.INTERNAL_SERVER_ERROR, code, message, cause);
    }
}
