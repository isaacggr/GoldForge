package com.isaacggr.goldforge.service;

import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier;
import com.isaacggr.goldforge.dto.auth.GoogleLoginRequestDTO;
import com.isaacggr.goldforge.exception.UnauthorizedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("Testes Unitários - GoogleTokenVerifierService")
class GoogleTokenVerifierServiceTest {

    @Mock
    private GoogleIdTokenVerifier verifier;

    @Mock
    private GoogleIdToken idToken;

    @Mock
    private GoogleIdToken.Payload payload;

    private GoogleTokenVerifierService service;

    @BeforeEach
    void setUp() {
        service = new GoogleTokenVerifierService(verifier);
    }

    @Test
    @DisplayName("Deve extrair e-mail e nome com sucesso quando o token for válido e e-mail estiver verificado")
    void verify_Success() throws Exception {
        when(verifier.verify("valid.token")).thenReturn(idToken);
        when(idToken.getPayload()).thenReturn(payload);
        when(payload.getEmailVerified()).thenReturn(true);
        when(payload.getEmail()).thenReturn("ISAAC@GMAIL.COM");
        when(payload.get("name")).thenReturn("Isaac Gregório");

        GoogleTokenVerifierService.GoogleUserData data = service.verify("valid.token");

        assertNotNull(data);
        assertEquals("isaac@gmail.com", data.email(), "E-mail deve ser normalizado em minúsculas");
        assertEquals("Isaac Gregório", data.name());
        assertTrue(data.emailVerified());
    }

    @Test
    @DisplayName("Deve lançar UnauthorizedException quando o token for nulo ou em branco")
    void verify_ThrowsUnauthorized_WhenTokenBlank() {
        assertThrows(UnauthorizedException.class, () -> service.verify(null));
        assertThrows(UnauthorizedException.class, () -> service.verify("   "));
    }

    @Test
    @DisplayName("Deve lançar UnauthorizedException quando o verificador rejeitar o token (retornar null)")
    void verify_ThrowsUnauthorized_WhenTokenInvalid() throws Exception {
        when(verifier.verify("invalid.token")).thenReturn(null);

        UnauthorizedException ex = assertThrows(UnauthorizedException.class, () -> service.verify("invalid.token"));
        assertEquals("Token do Google inválido ou expirado", ex.getMessage());
    }

    @Test
    @DisplayName("Deve lançar UnauthorizedException quando o e-mail não estiver verificado no Google")
    void verify_ThrowsUnauthorized_WhenEmailNotVerified() throws Exception {
        when(verifier.verify("unverified.token")).thenReturn(idToken);
        when(idToken.getPayload()).thenReturn(payload);
        when(payload.getEmailVerified()).thenReturn(false);

        UnauthorizedException ex = assertThrows(UnauthorizedException.class, () -> service.verify("unverified.token"));
        assertEquals("O e-mail da conta Google não foi verificado.", ex.getMessage());
    }

    @Test
    @DisplayName("Deve lançar UnauthorizedException quando ocorrer erro de segurança ao verificar")
    void verify_ThrowsUnauthorized_OnSecurityException() throws Exception {
        when(verifier.verify("error.token")).thenThrow(new GeneralSecurityException("Assinatura inválida"));

        UnauthorizedException ex = assertThrows(UnauthorizedException.class, () -> service.verify("error.token"));
        assertEquals("Falha na validação das credenciais do Google", ex.getMessage());
    }

    @Test
    @DisplayName("Deve validar access token OAuth 2.0 via tokeninfo + userinfo quando clientId corresponder")
    void verifyAccessToken_Success() {
        String clientId = "test-client-id.apps.googleusercontent.com";
        GoogleTokenVerifierService accessService = new GoogleTokenVerifierService(
                verifier,
                clientId,
                (url, bearer) -> {
                    if (url.contains("tokeninfo")) {
                        return Map.of(
                                "aud", clientId,
                                "email", "ISAAC@GMAIL.COM",
                                "email_verified", "true"
                        );
                    }
                    return Map.of(
                            "email", "ISAAC@GMAIL.COM",
                            "email_verified", true,
                            "name", "Isaac Gregório"
                    );
                }
        );

        GoogleTokenVerifierService.GoogleUserData data =
                accessService.verifyCredentials(new GoogleLoginRequestDTO(null, "ya29.valid.token"));

        assertNotNull(data);
        assertEquals("isaac@gmail.com", data.email());
        assertEquals("Isaac Gregório", data.name());
        assertTrue(data.emailVerified());
    }

    @Test
    @DisplayName("Deve manter validação via tokeninfo mesmo se userinfo falhar temporariamente")
    void verifyAccessToken_FallsBackToTokenInfo_WhenUserInfoFails() {
        String clientId = "test-client-id.apps.googleusercontent.com";
        GoogleTokenVerifierService accessService = new GoogleTokenVerifierService(
                verifier,
                clientId,
                (url, bearer) -> {
                    if (url.contains("tokeninfo")) {
                        return Map.of(
                                "azp", clientId,
                                "email", "user@example.com",
                                "email_verified", "true"
                        );
                    }
                    throw new IOException("Timeout em userinfo");
                }
        );

        GoogleTokenVerifierService.GoogleUserData data = accessService.verifyAccessToken("ya29.valid.token");

        assertEquals("user@example.com", data.email());
        assertNull(data.name());
        assertTrue(data.emailVerified());
    }

    @Test
    @DisplayName("Deve rejeitar access token quando aud/azp não pertencer ao clientId configurado")
    void verifyAccessToken_ThrowsUnauthorized_WhenClientIdMismatch() {
        GoogleTokenVerifierService accessService = new GoogleTokenVerifierService(
                verifier,
                "meu-client-id.apps.googleusercontent.com",
                (url, bearer) -> Map.of(
                        "aud", "outro-app-client-id.apps.googleusercontent.com",
                        "email", "attacker@example.com",
                        "email_verified", "true"
                )
        );

        UnauthorizedException ex = assertThrows(
                UnauthorizedException.class,
                () -> accessService.verifyAccessToken("ya29.foreign.token")
        );
        assertEquals("Token do Google inválido ou expirado", ex.getMessage());
    }

    @Test
    @DisplayName("Deve rejeitar access token quando tokeninfo retornar inválido (null)")
    void verifyAccessToken_ThrowsUnauthorized_WhenTokenInfoNull() {
        GoogleTokenVerifierService accessService = new GoogleTokenVerifierService(
                verifier,
                "meu-client-id",
                (url, bearer) -> null
        );

        UnauthorizedException ex = assertThrows(
                UnauthorizedException.class,
                () -> accessService.verifyAccessToken("ya29.expired")
        );
        assertEquals("Token do Google inválido ou expirado", ex.getMessage());
    }

    @Test
    @DisplayName("Deve rejeitar access token quando o e-mail não estiver verificado no Google")
    void verifyAccessToken_ThrowsUnauthorized_WhenEmailNotVerified() {
        String clientId = "meu-client-id";
        GoogleTokenVerifierService accessService = new GoogleTokenVerifierService(
                verifier,
                clientId,
                (url, bearer) -> Map.of(
                        "aud", clientId,
                        "email", "user@example.com",
                        "email_verified", "false"
                )
        );

        UnauthorizedException ex = assertThrows(
                UnauthorizedException.class,
                () -> accessService.verifyAccessToken("ya29.unverified")
        );
        assertEquals("O e-mail da conta Google não foi verificado.", ex.getMessage());
    }

    @Test
    @DisplayName("Deve lançar UnauthorizedException quando DTO de login Google não informar nenhum token")
    void verifyDto_ThrowsUnauthorized_WhenNoTokenProvided() {
        assertThrows(UnauthorizedException.class, () -> service.verifyCredentials(null));
        assertThrows(UnauthorizedException.class, () -> service.verifyCredentials(new GoogleLoginRequestDTO(null, "  ")));
    }

    @Test
    @DisplayName("Deve operar em modo fail-closed quando GOOGLE_CLIENT_ID não estiver configurado")
    void verify_AndVerifyAccessToken_FailClosed_WhenClientIdMissing() {
        GoogleTokenVerifierService unconfigured = new GoogleTokenVerifierService(
                verifier,
                "",
                (url, bearer) -> Map.of("aud", "qualquer", "email", "user@example.com", "email_verified", "true")
        );

        UnauthorizedException idEx = assertThrows(UnauthorizedException.class, () -> unconfigured.verify("valid.token"));
        assertTrue(idEx.getMessage().contains("não está configurado"));

        UnauthorizedException accessEx = assertThrows(UnauthorizedException.class, () -> unconfigured.verifyAccessToken("ya29.token"));
        assertTrue(accessEx.getMessage().contains("não está configurado"));
    }
}
