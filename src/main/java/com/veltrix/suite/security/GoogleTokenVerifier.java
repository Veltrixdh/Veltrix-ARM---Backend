package com.veltrix.suite.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;

/**
 * Verifies Google ID tokens against Google tokeninfo endpoint checking signature, aud, iss, exp, email_verified (ACC-03).
 */
@Service
public class GoogleTokenVerifier {

    private static final Set<String> VALID_ISSUERS = Set.of("https://accounts.google.com", "accounts.google.com");

    private final String clientId;
    private final String tokenInfoUrl;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    public record VerifiedGoogleIdentity(String sub, String email, String name, String picture, boolean emailVerified) {}

    public GoogleTokenVerifier(
            @Value("${veltrix.google.client-id:}") String clientId,
            @Value("${veltrix.google.tokeninfo-url:https://oauth2.googleapis.com/tokeninfo}") String tokenInfoUrl,
            ObjectMapper objectMapper) {
        this.clientId = clientId;
        this.tokenInfoUrl = tokenInfoUrl;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    public Optional<VerifiedGoogleIdentity> verifyIdToken(String idToken, String expectedNonce) {
        if (idToken == null || idToken.isBlank() || idToken.split("\\.").length != 3) {
            return Optional.empty();
        }
        if (clientId == null || clientId.isBlank()) {
            return Optional.empty();
        }
        try {
            String url = tokenInfoUrl + "?id_token=" + URLEncoder.encode(idToken, StandardCharsets.UTF_8);
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .GET()
                    .timeout(Duration.ofSeconds(5))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) {
                return Optional.empty();
            }
            JsonNode json = objectMapper.readTree(resp.body());
            String aud = json.path("aud").asText("");
            String iss = json.path("iss").asText("");
            long exp = json.path("exp").asLong(0L);
            boolean emailVerified = "true".equalsIgnoreCase(json.path("email_verified").asText("false"))
                    || json.path("email_verified").asBoolean(false);
            String sub = json.path("sub").asText("");
            String email = json.path("email").asText("").trim().toLowerCase();
            String name = json.path("name").asText("");
            String picture = json.path("picture").asText(null);
            String nonce = json.path("nonce").asText("");

            if (!clientId.equals(aud)) return Optional.empty();
            if (!VALID_ISSUERS.contains(iss)) return Optional.empty();
            if (exp <= Instant.now().getEpochSecond()) return Optional.empty();
            if (!emailVerified || sub.isBlank() || email.isBlank()) return Optional.empty();
            if (expectedNonce != null && !expectedNonce.isBlank() && !expectedNonce.equals(nonce)) return Optional.empty();

            return Optional.of(new VerifiedGoogleIdentity(sub, email, name.isBlank() ? email.split("@")[0] : name, picture, true));
        } catch (Exception e) {
            return Optional.empty();
        }
    }
}
