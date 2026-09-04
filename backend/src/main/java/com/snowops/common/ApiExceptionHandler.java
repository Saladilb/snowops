package com.snowops.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MissingServletRequestPartException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
public class ApiExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(DomainException.class)
    ResponseEntity<ProblemDetail> domain(DomainException exception) {
        if (exception.status().is5xxServerError()) {
            log.error("SnowOps domain failure [{}]", exception.code(), exception);
        }
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(exception.status(), exception.getMessage());
        problem.setTitle("Операция SnowOps не выполнена");
        problem.setType(problemType(exception.code()));
        problem.setProperty("code", exception.code());
        return ResponseEntity.status(exception.status()).body(decorate(problem));
    }


    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<ProblemDetail> authentication(AuthenticationException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED,
            "Неверный логин или пароль");
        problem.setTitle("Ошибка авторизации");
        problem.setType(problemType("AUTHENTICATION_FAILED"));
        problem.setProperty("code", "AUTHENTICATION_FAILED");
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(decorate(problem));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ProblemDetail> responseStatus(ResponseStatusException exception) {
        HttpStatus status = HttpStatus.valueOf(exception.getStatusCode().value());
        String detail = exception.getReason() == null ? "Операция не выполнена" : exception.getReason();
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle("Ошибка SnowOps");
        problem.setType(problemType("HTTP_" + status.value()));
        problem.setProperty("code", "HTTP_" + status.value());
        return ResponseEntity.status(status).body(decorate(problem));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ProblemDetail> validation(MethodArgumentNotValidException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Проверьте заполнение полей");
        problem.setTitle("Некорректный запрос");
        problem.setType(problemType("VALIDATION_ERROR"));
        problem.setProperty("code", "VALIDATION_ERROR");
        Map<String, String> errors = new LinkedHashMap<>();
        exception.getBindingResult().getFieldErrors().forEach(error -> errors.put(error.getField(), error.getDefaultMessage()));
        problem.setProperty("errors", errors);
        return ResponseEntity.badRequest().body(decorate(problem));
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ProblemDetail> accessDenied(AccessDeniedException exception) {
        return problem(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Доступ запрещён",
            "У вас нет доступа к этой операции SnowOps.");
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ProblemDetail> uploadTooLarge(MaxUploadSizeExceededException exception) {
        return problem(HttpStatus.PAYLOAD_TOO_LARGE, "UPLOAD_TOO_LARGE", "Файл слишком большой",
            "Размер загружаемого файла превышает допустимый лимит.");
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ProblemDetail> unsupportedMedia(HttpMediaTypeNotSupportedException exception) {
        return problem(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", "Формат не поддерживается",
            "Формат запроса или файла не поддерживается SnowOps.");
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MissingServletRequestPartException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ProblemDetail> malformedRequest(Exception exception) {
        return problem(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST", "Некорректный запрос",
            "Проверьте формат и обязательные поля запроса.");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<ProblemDetail> badRequest(IllegalArgumentException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
            exception.getMessage() == null ? "Некорректные данные запроса" : exception.getMessage());
        problem.setTitle("Некорректная операция");
        problem.setType(problemType("INVALID_ARGUMENT"));
        problem.setProperty("code", "INVALID_ARGUMENT");
        return ResponseEntity.badRequest().body(decorate(problem));
    }

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    ResponseEntity<ProblemDetail> optimisticConflict(ObjectOptimisticLockingFailureException exception) {
        log.info("SnowOps optimistic locking conflict: {}", exception.getMessage());
        return problem(HttpStatus.CONFLICT, "CONCURRENT_MODIFICATION", "Данные уже изменены",
            "Другой пользователь изменил этот объект. Обновите страницу и повторите действие.");
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<ProblemDetail> conflict(DataIntegrityViolationException exception) {
        IntegrityConflict known = knownIntegrityConflict(exception);
        if (known != null) {
            log.info("SnowOps integrity conflict [{}]", known.code());
            return problem(HttpStatus.CONFLICT, known.code(), known.title(), known.detail());
        }
        log.warn("SnowOps data integrity conflict", exception);
        return problem(HttpStatus.CONFLICT, "DATA_CONFLICT", "Конфликт данных",
            "Изменение конфликтует с существующими данными SnowOps");
    }


    private IntegrityConflict knownIntegrityConflict(DataIntegrityViolationException exception) {
        String message = exception.getMostSpecificCause().getMessage();
        String normalized = message == null ? "" : message.toLowerCase(java.util.Locale.ROOT);
        if (normalized.contains("ex_contractor_rates_active_period")) {
            return new IntegrityConflict("CONTRACTOR_RATE_PERIOD_OVERLAP", "Периоды тарифов пересекаются",
                "Активный тариф с таким уровнем применимости уже действует в указанном периоде.");
        }
        if (normalized.contains("ex_season_budgets_period")
            || normalized.contains("season budget period overlaps an existing budget")) {
            return new IntegrityConflict("SEASON_BUDGET_PERIOD_OVERLAP", "Периоды бюджетов пересекаются",
                "Для посёлка уже существует сезонный бюджет с пересекающимся периодом.");
        }
        return null;
    }

    private record IntegrityConflict(String code, String title, String detail) {
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> unexpected(Exception exception) {
        log.error("Unexpected SnowOps request failure", exception);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR,
            "Внутренняя ошибка SnowOps. Повторите операцию или передайте администратору время ошибки.");
        problem.setTitle("Внутренняя ошибка");
        problem.setType(problemType("INTERNAL_ERROR"));
        problem.setProperty("code", "INTERNAL_ERROR");
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(decorate(problem));
    }

    private URI problemType(String code) {
        return URI.create("urn:snowops:problem:" + code.toLowerCase().replace('_', '-'));
    }
    private ResponseEntity<ProblemDetail> problem(HttpStatus status, String code, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        problem.setType(problemType(code));
        problem.setProperty("code", code);
        return ResponseEntity.status(status).body(decorate(problem));
    }

    private ProblemDetail decorate(ProblemDetail problem) {
        String requestId = MDC.get(RequestIdFilter.MDC_KEY);
        if (requestId != null) problem.setProperty("requestId", requestId);
        return problem;
    }

}
