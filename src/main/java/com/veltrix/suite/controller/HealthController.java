package com.veltrix.suite.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.Map;

@RestController
@RequestMapping({"/health", "/api/health"})
public class HealthController {

    @GetMapping
    public ResponseEntity<Map<String, Object>> healthCheck() {
        return ResponseEntity.ok(Map.of(
                "status", "UP",
                "framework", "Spring Boot 3.3.5",
                "security", "Spring Security 6.3.4 (JWT enabled)",
                "timestamp", LocalDateTime.now().toString()
        ));
    }
}
