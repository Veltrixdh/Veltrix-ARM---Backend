package com.veltrix.suite.security;

import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Map<String, Object>> handleApiException(ApiException ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", ex.getMessage());
        body.put("message", ex.getMessage());
        body.put("code", ex.getCode());
        Map<String, Object> details = new LinkedHashMap<>();
        if (ex.getCode() != null) details.put("code", ex.getCode());
        if (ex.getFields() != null && !ex.getFields().isEmpty()) {
            details.put("fields", ex.getFields());
            body.put("field", ex.getFields().get(0).get("field"));
        }
        if (!details.isEmpty()) body.put("details", details);
        String cid = MDC.get("correlationId");
        if (cid != null) body.put("correlationId", cid);
        return ResponseEntity.status(ex.getStatus()).body(body);
    }

    @ExceptionHandler(org.springframework.web.bind.MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(org.springframework.web.bind.MethodArgumentNotValidException ex) {
        java.util.List<Map<String, String>> fields = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> Map.of("field", fe.getField(), "message", fe.getDefaultMessage() != null ? fe.getDefaultMessage() : "Valor inválido"))
                .toList();
        String firstMsg = fields.isEmpty() ? "Datos inválidos." : fields.get(0).get("message");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", firstMsg);
        body.put("message", firstMsg);
        body.put("code", "VALIDATION_ERROR");
        body.put("details", Map.of("code", "VALIDATION_ERROR", "fields", fields));
        String cid = MDC.get("correlationId");
        if (cid != null) body.put("correlationId", cid);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleMalformedJson(HttpMessageNotReadableException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of(
                "error", "Formato de solicitud inválido.",
                "code", "INVALID_PAYLOAD"
        ));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleUnexpected(Exception ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", "Error interno del servidor.");
        body.put("code", "INTERNAL_ERROR");
        String cid = MDC.get("correlationId");
        if (cid != null) body.put("correlationId", cid);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(body);
    }
}
