package com.veltrix.suite.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Public versioned legal document metadata (SEC-05).
 */
@RestController
@RequestMapping({"/legal", "/api/legal"})
public class LegalController {

    private final String termsVersion;
    private final String privacyVersion;
    private final String securityVersion;
    private final String contactEmail;

    public LegalController(
            @Value("${veltrix.legal.terms-version:2026-11-30-v2.0}") String termsVersion,
            @Value("${veltrix.legal.privacy-version:2026-11-30-v2.0}") String privacyVersion,
            @Value("${veltrix.legal.security-version:2026-11-30-v2.0}") String securityVersion,
            @Value("${veltrix.legal.contact-email:privacidad@veltrix.co}") String contactEmail) {
        this.termsVersion = termsVersion;
        this.privacyVersion = privacyVersion;
        this.securityVersion = securityVersion;
        this.contactEmail = contactEmail;
    }

    @GetMapping("/documents")
    public ResponseEntity<Map<String, Object>> listLegalDocuments() {
        return ResponseEntity.ok(Map.of(
                "contactEmail", contactEmail,
                "documents", List.of(
                        Map.of("id", "privacidad", "title", "Política de Privacidad y Tratamiento de Datos", "version", privacyVersion, "route", "/privacidad", "effectiveDate", "2026-11-30"),
                        Map.of("id", "terminos", "title", "Términos y Condiciones de Uso", "version", termsVersion, "route", "/terminos", "effectiveDate", "2026-11-30"),
                        Map.of("id", "seguridad", "title", "Política de Seguridad de la Información", "version", securityVersion, "route", "/seguridad-legal", "effectiveDate", "2026-11-30")
                )
        ));
    }
}
