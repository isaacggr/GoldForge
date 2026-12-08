package com.isaacggr.goldforge.service;

import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier;
import com.google.api.client.googleapis.javanet.GoogleNetHttpTransport;
import com.google.api.client.json.GenericJson;
import com.google.api.client.json.JsonFactory;
import com.google.api.client.json.gson.GsonFactory;
import com.isaacggr.goldforge.config.GoogleAuthProperties;
import com.isaacggr.goldforge.dto.auth.GoogleLoginRequestDTO;
import com.isaacggr.goldforge.exception.UnauthorizedException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.Collections;
import java.util.Map;

/**
 * Serviço responsável por validar credenciais do Google (ID Token JWT ou Access Token OAuth 2.0)
 * junto às chaves públicas e endpoints oficiais do Google.
 */
@Slf4j
@Service
public class GoogleTokenVerifierService {

    private static final String TOKENINFO_ENDPOINT = "https://oauth2.googleapis.com/tokeninfo?access_token=";
    private static final String USERINFO_ENDPOINT = "https://www.googleapis.com/oauth2/v3/userinfo";
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(5);
    private static final JsonFactory JSON_FACTORY = GsonFactory.getDefaultInstance();

    public record GoogleUserData(String email, String name, boolean emailVerified) {}

    @FunctionalInterface
    interface GoogleEndpointClient {
        Map<String, Object> getJson(String url, String bearerToken) throws IOException, InterruptedException;
    }

    private final GoogleIdTokenVerifier verifier;
    private final String expectedClientId;
    private final GoogleEndpointClient endpointClient;

    @Autowired
    public GoogleTokenVerifierService(GoogleAuthProperties properties) {
        String configuredClientId = properties != null && hasText(properties.getClientId())
                ? properties.getClientId().trim()
                : "";
        try {
            GoogleIdTokenVerifier.Builder builder = new GoogleIdTokenVerifier.Builder(
                    GoogleNetHttpTransport.newTrustedTransport(),
                    GsonFactory.getDefaultInstance());
            if (hasText(configuredClientId)) {
                builder.setAudience(Collections.singletonList(configuredClientId));
            } else {
                builder.setAudience(Collections.emptyList());
            }
            this.verifier = builder.build();
        } catch (GeneralSecurityException | IOException ex) {
            throw new IllegalStateException("Falha ao inicializar o verificador de tokens Google", ex);
        }
        this.expectedClientId = configuredClientId;
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(HTTP_TIMEOUT)
                .build();
        this.endpointClient = (url, bearerToken) -> executeGetJson(httpClient, url, bearerToken);
    }

    public GoogleTokenVerifierService(GoogleIdTokenVerifier verifier) {
        this(verifier, "test-configured-client-id", (url, bearerToken) -> Map.of());
    }

    GoogleTokenVerifierService(
            GoogleIdTokenVerifier verifier,
            String expectedClientId,
            GoogleEndpointClient endpointClient
    ) {
        this.verifier = verifier;
        this.expectedClientId = expectedClientId;
        this.endpointClient = endpointClient;
    }

    public GoogleUserData verifyCredentials(GoogleLoginRequestDTO dto) {
        if (dto == null) {
            throw new UnauthorizedException("Token do Google não fornecido");
        }
        if (hasText(dto.idToken())) {
            return verify(dto.idToken());
        }
        if (hasText(dto.accessToken())) {
            return verifyAccessToken(dto.accessToken());
        }
        throw new UnauthorizedException("Token do Google não fornecido");
    }

    public GoogleUserData verify(String idTokenString) {
        if (!hasText(idTokenString)) {
            throw new UnauthorizedException("Token do Google não fornecido");
        }
        if (!hasText(expectedClientId)) {
            log.warn("⚠️ [GOOGLE AUTH] Login Google recusado: GOOGLE_CLIENT_ID não configurado.");
            throw new UnauthorizedException("Login com Google não está configurado neste ambiente.");
        }

        try {
            GoogleIdToken idToken = verifier.verify(idTokenString.trim());
            if (idToken == null) {
                log.warn("⚠️ [GOOGLE AUTH] Token rejeitado pela validação de assinatura ou audiência.");
                throw new UnauthorizedException("Token do Google inválido ou expirado");
            }

            GoogleIdToken.Payload payload = idToken.getPayload();
            return buildValidatedUserData(
                    Boolean.TRUE.equals(payload.getEmailVerified()),
                    payload.getEmail(),
                    asString(payload.get("name"))
            );
        } catch (GeneralSecurityException | IOException ex) {
            log.error("Erro ao validar token Google: {}", ex.getMessage());
            throw new UnauthorizedException("Falha na validação das credenciais do Google");
        }
    }

    public GoogleUserData verifyAccessToken(String accessTokenString) {
        if (!hasText(accessTokenString)) {
            throw new UnauthorizedException("Token do Google não fornecido");
        }
        if (!hasText(expectedClientId)) {
            log.warn("⚠️ [GOOGLE AUTH] Access token recusado: GOOGLE_CLIENT_ID não configurado.");
            throw new UnauthorizedException("Login com Google não está configurado neste ambiente.");
        }

        String trimmedToken = accessTokenString.trim();
        try {
            String encodedToken = URLEncoder.encode(trimmedToken, StandardCharsets.UTF_8);
            Map<String, Object> tokenInfo = endpointClient.getJson(TOKENINFO_ENDPOINT + encodedToken, null);
            if (tokenInfo == null || tokenInfo.isEmpty()) {
                log.warn("⚠️ [GOOGLE AUTH] Access token rejeitado pelo endpoint tokeninfo.");
                throw new UnauthorizedException("Token do Google inválido ou expirado");
            }

            String aud = asString(tokenInfo.get("aud"));
            String azp = asString(tokenInfo.get("azp"));
            if (!expectedClientId.equals(aud) && !expectedClientId.equals(azp)) {
                log.warn("⚠️ [GOOGLE AUTH] Access token rejeitado por divergência de clientId.");
                throw new UnauthorizedException("Token do Google inválido ou expirado");
            }

            Map<String, Object> userInfo = fetchUserInfoSafely(trimmedToken);
            boolean emailVerified = isEmailVerified(tokenInfo, userInfo);
            String email = firstNonBlank(asString(userInfo.get("email")), asString(tokenInfo.get("email")));
            String name = asString(userInfo.get("name"));

            return buildValidatedUserData(emailVerified, email, name);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.error("Validação do access token Google interrompida");
            throw new UnauthorizedException("Falha na validação das credenciais do Google");
        } catch (IOException ex) {
            log.error("Erro de comunicação ao validar access token Google: {}", ex.getMessage());
            throw new UnauthorizedException("Falha na validação das credenciais do Google");
        }
    }

    private Map<String, Object> fetchUserInfoSafely(String accessToken) throws InterruptedException {
        try {
            Map<String, Object> userInfo = endpointClient.getJson(USERINFO_ENDPOINT, accessToken);
            return userInfo != null ? userInfo : Map.of();
        } catch (IOException ex) {
            log.debug("Não foi possível consultar userinfo do Google: {}", ex.getMessage());
            return Map.of();
        }
    }

    private GoogleUserData buildValidatedUserData(boolean emailVerified, String email, String name) {
        if (!emailVerified) {
            throw new UnauthorizedException("O e-mail da conta Google não foi verificado.");
        }
        if (!hasText(email)) {
            throw new UnauthorizedException("E-mail ausente nas credenciais do Google.");
        }
        return new GoogleUserData(email.trim().toLowerCase(), name, true);
    }

    private static Map<String, Object> executeGetJson(HttpClient httpClient, String url, String bearerToken)
            throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(HTTP_TIMEOUT)
                .header("Accept", "application/json")
                .GET();

        if (hasText(bearerToken)) {
            builder.header("Authorization", "Bearer " + bearerToken);
        }

        HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        int status = response.statusCode();
        if (status >= 400 && status < 500) {
            return null;
        }
        if (status < 200 || status >= 300) {
            throw new IOException("Google respondeu com status HTTP " + status);
        }

        return JSON_FACTORY.fromString(response.body(), GenericJson.class);
    }

    private static boolean isEmailVerified(Map<String, Object> tokenInfo, Map<String, Object> userInfo) {
        if (userInfo.containsKey("email_verified")) {
            return isTruthy(userInfo.get("email_verified"));
        }
        return isTruthy(tokenInfo.get("email_verified"));
    }

    private static boolean isTruthy(Object value) {
        return Boolean.TRUE.equals(value) || "true".equalsIgnoreCase(String.valueOf(value));
    }

    private static String asString(Object value) {
        return value != null ? String.valueOf(value) : null;
    }

    private static String firstNonBlank(String primary, String fallback) {
        return hasText(primary) ? primary : fallback;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
