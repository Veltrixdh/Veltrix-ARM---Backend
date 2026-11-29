package com.veltrix.suite.controller;

import com.veltrix.suite.routing.Ruta;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Controller REST y utilitario para el enrutamiento y guardias de seguridad en Veltrix Suite.
 */
@RestController
@RequestMapping({"/routes", "/api/routes"})
public class RutaController {

    public static String normalizar(String url) {
        return Ruta.normalizarUrl(url);
    }

    public static boolean esProtegida(String seccion) {
        return Ruta.esProtegida(seccion);
    }

    public static Ruta.ResultadoGuardia validar(String url, boolean autenticado) {
        return Ruta.validarAcceso(url, autenticado);
    }

    @PostMapping("/normalize")
    public ResponseEntity<Map<String, String>> normalizeRoute(@RequestBody Map<String, String> body) {
        String url = body.getOrDefault("url", "/");
        String normalized = Ruta.normalizarUrl(url);
        return ResponseEntity.ok(Map.of("normalizedUrl", normalized));
    }

    @PostMapping("/validate")
    public ResponseEntity<Map<String, Object>> validateRoute(@RequestBody Map<String, Object> body) {
        String url = (String) body.getOrDefault("url", "/");
        boolean authenticated = Boolean.TRUE.equals(body.get("authenticated"));

        Ruta.ResultadoGuardia resultado = Ruta.validarAcceso(url, authenticated);

        return ResponseEntity.ok(Map.of(
                "allowed", resultado.isPermitido(),
                "destination", resultado.getUrlDestino(),
                "message", resultado.getMensaje()
        ));
    }
}
