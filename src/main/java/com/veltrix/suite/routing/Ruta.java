package com.veltrix.suite.routing;

import java.io.Serializable;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.*;

/**
 * Ruta.java
 *
 * Clase para la normalización, sanitización, enrutamiento y guardias de seguridad
 * en Veltrix Suite.
 *
 * Evita la persistencia de rutas residuales como '/api/auth/google#/ventas',
 * estandariza los fragmentos SPA (#/inicio, #/ventas, etc.) y garantiza que los usuarios
 * no autenticados sean redirigidos al módulo de acceso seguro.
 */
public class Ruta implements Serializable {

    private static final long serialVersionUID = 1L;

    // Rutas protegidas que requieren sesión activa obligatoria (incluyendo el centro de mando)
    public static final Set<String> RUTAS_PROTEGIDAS = Collections.unmodifiableSet(
        new HashSet<>(Arrays.asList(
            "inicio",
            "agentes",
            "ventas",
            "finanzas",
            "proyectos",
            "equipo",
            "automatizaciones",
            "reuniones",
            "conocimiento",
            "reportes",
            "integraciones",
            "seguridad",
            "configuracion",
            "plataforma"
        ))
    );

    // Rutas públicas accesibles sin autenticación
    public static final Set<String> RUTAS_PUBLICAS = Collections.unmodifiableSet(
        new HashSet<>(Arrays.asList(
            "landing",
            "login",
            "registro",
            "recuperar",
            "verificar",
            "restablecer",
            "invitacion",
            "privacidad",
            "terminos",
            "seguridad-legal",
            "ayuda"
        ))
    );

    private String path;
    private String hash;
    private Map<String, String> parametros;
    private boolean requiereAutenticacion;

    public Ruta() {
        this.path = "/";
        this.hash = "inicio";
        this.parametros = new HashMap<>();
        this.requiereAutenticacion = false;
    }

    public Ruta(String rawUrl) {
        this.parametros = new HashMap<>();
        analizarYNormalizar(rawUrl);
    }

    /**
     * Limpia y normaliza cualquier URL entrante, eliminando residuos como '/api/auth/google'.
     * Devuelve una ruta canónica formateada como '/#/<seccion>'.
     */
    public static String normalizarUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) {
            return "/#/inicio";
        }

        String url = rawUrl.trim();

        // 1. Detectar y limpiar prefijos residuales de backend/OAuth (/api/auth/google, /api/auth/callback)
        if (url.contains("/api/auth")) {
            int hashIndex = url.indexOf("#");
            if (hashIndex != -1) {
                url = "/" + url.substring(hashIndex);
            } else {
                url = "/#/inicio";
            }
        }

        // 2. Extraer y sanear el hash
        String cleanHash = "inicio";
        int hashIdx = url.indexOf("#");
        if (hashIdx != -1) {
            cleanHash = url.substring(hashIdx + 1);
            if (cleanHash.startsWith("/")) {
                cleanHash = cleanHash.substring(1);
            }
            int queryIdx = cleanHash.indexOf("?");
            if (queryIdx != -1) {
                cleanHash = cleanHash.substring(0, queryIdx);
            }
        }

        if (cleanHash.isEmpty()) {
            cleanHash = "inicio";
        }

        return "/#/" + cleanHash;
    }

    /**
     * Verifica si una sección específica requiere autenticación.
     */
    public static boolean esProtegida(String seccion) {
        if (seccion == null) return false;
        String limpia = seccion.replace("#", "").replace("/", "").trim().toLowerCase();
        int query = limpia.indexOf("?");
        if (query != -1) {
            limpia = limpia.substring(0, query);
        }
        return RUTAS_PROTEGIDAS.contains(limpia);
    }

    /**
     * Evalúa el acceso de un usuario a la ruta solicitada.
     * Si no está autenticado y la ruta es protegida, devuelve la URL de redirección al login.
     */
    public static ResultadoGuardia validarAcceso(String rutaSolicitada, boolean estaAutenticado) {
        String urlNormalizada = normalizarUrl(rutaSolicitada);
        String seccion = extraerSeccion(urlNormalizada);

        if (!estaAutenticado && esProtegida(seccion)) {
            String destinoRedireccion = "/#/login?redirect=" + seccion + "&reason=auth_required";
            return new ResultadoGuardia(false, destinoRedireccion, "Acceso restringido. Se requiere inicio de sesión.");
        }

        return new ResultadoGuardia(true, urlNormalizada, "Acceso concedido.");
    }

    /**
     * Extrae el nombre de la sección de una URL.
     */
    public static String extraerSeccion(String url) {
        if (url == null) return "inicio";
        int hash = url.indexOf("#/");
        if (hash != -1) {
            String sub = url.substring(hash + 2);
            int q = sub.indexOf("?");
            return (q != -1) ? sub.substring(0, q) : sub;
        }
        return "inicio";
    }

    private void analizarYNormalizar(String rawUrl) {
        String canonica = normalizarUrl(rawUrl);
        this.path = "/";
        this.hash = extraerSeccion(canonica);
        this.requiereAutenticacion = esProtegida(this.hash);
    }

    // Getters y Setters
    public String getPath() { return path; }
    public void setPath(String path) { this.path = path; }

    public String getHash() { return hash; }
    public void setHash(String hash) {
        this.hash = hash;
        this.requiereAutenticacion = esProtegida(hash);
    }

    public boolean isRequiereAutenticacion() { return requiereAutenticacion; }

    public Map<String, String> getParametros() { return parametros; }

    public String toUrlCanonica() {
        return path + "#/" + hash;
    }

    /**
     * Clase auxiliar para los resultados de la guardia de seguridad de rutas.
     */
    public static class ResultadoGuardia {
        private final boolean permitido;
        private final String urlDestino;
        private final String mensaje;

        public ResultadoGuardia(boolean permitido, String urlDestino, String mensaje) {
            this.permitido = permitido;
            this.urlDestino = urlDestino;
            this.mensaje = mensaje;
        }

        public boolean isPermitido() { return permitido; }
        public String getUrlDestino() { return urlDestino; }
        public String getMensaje() { return mensaje; }
    }
}
