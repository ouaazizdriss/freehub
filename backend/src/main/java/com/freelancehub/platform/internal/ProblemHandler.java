package com.freelancehub.platform.internal;

import com.freelancehub.shared.ApiException;
import com.freelancehub.shared.CurrentUser;
import com.freelancehub.shared.SecurityEvent;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import tools.jackson.databind.json.JsonMapper;

/** Erreurs en {@code application/problem+json} (RFC 9457, contrat 2.4 § 4.2). Jamais de trace ni de SQL. */
@RestControllerAdvice
class ProblemHandler {

    private static final Logger log = LoggerFactory.getLogger(ProblemHandler.class);
    private static final MediaType PROBLEM = MediaType.APPLICATION_PROBLEM_JSON;

    private final ApplicationEventPublisher events;

    ProblemHandler(ApplicationEventPublisher events) {
        this.events = events;
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Map<String, Object>> api(ApiException e, HttpServletRequest req) {
        if (e instanceof ApiException.Forbidden) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("path", req.getRequestURI());
            CurrentUser.find().ifPresent(u -> details.put("role", u.role().name()));
            events.publishEvent(new SecurityEvent("ACCESS_DENIED", CurrentUser.find().map(CurrentUser::id).orElse(null), details));
        }
        ResponseEntity.BodyBuilder b = ResponseEntity.status(e.status()).contentType(PROBLEM);
        if (e instanceof ApiException.RateLimited) b.header(HttpHeaders.RETRY_AFTER, "60");
        if (e instanceof ApiException.Busy) b.header(HttpHeaders.RETRY_AFTER, "5");
        return b.body(body(e, req.getRequestURI()));
    }

    @ExceptionHandler({AccessDeniedException.class, AuthorizationDeniedException.class})
    ResponseEntity<Map<String, Object>> denied(RuntimeException e, HttpServletRequest req) {
        return api(new ApiException.Forbidden(), req);
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HandlerMethodValidationException.class,
            HttpMessageNotReadableException.class, MissingServletRequestParameterException.class,
            MethodArgumentTypeMismatchException.class, MissingServletRequestPartException.class})
    ResponseEntity<Map<String, Object>> invalid(Exception e, HttpServletRequest req) {
        List<ApiException.FieldError> errors = e instanceof MethodArgumentNotValidException m
                ? m.getBindingResult().getFieldErrors().stream()
                        .map(f -> new ApiException.FieldError("/" + f.getField().replace('.', '/'), f.getDefaultMessage()))
                        .toList()
                : List.of();
        return api(new ApiException.Validation("Entrée invalide.", errors), req);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<Map<String, Object>> tooLarge(Exception e, HttpServletRequest req) {
        return api(new ApiException.Validation("Fichier trop lourd."), req);
    }

    @ExceptionHandler({NoResourceFoundException.class, HttpRequestMethodNotSupportedException.class})
    ResponseEntity<Map<String, Object>> notFound(Exception e, HttpServletRequest req) {
        return api(new ApiException.NotFound(), req);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, Object>> unexpected(Exception e, HttpServletRequest req) {
        String id = UUID.randomUUID().toString();
        log.error("Erreur inattendue [{}] sur {}", id, req.getRequestURI(), e);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "/problems/internal");
        body.put("title", "Erreur inattendue");
        body.put("status", 500);
        body.put("detail", "Erreur inattendue. Référence : " + id);
        body.put("instance", req.getRequestURI());
        return ResponseEntity.status(500).contentType(PROBLEM).body(body);
    }

    static Map<String, Object> body(ApiException e, String instance) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", e.type());
        body.put("title", e.title());
        body.put("status", e.status());
        body.put("detail", e.getMessage());
        body.put("instance", instance);
        body.putAll(e.extensions());
        return body;
    }

    /** Écriture directe (filtres de sécurité, hors MVC). */
    static void write(HttpServletResponse res, JsonMapper json, ApiException e, String instance) throws IOException {
        res.setStatus(e.status());
        res.setContentType(PROBLEM.toString());
        res.setCharacterEncoding("UTF-8");
        json.writeValue(res.getOutputStream(), body(e, instance));
    }
}
