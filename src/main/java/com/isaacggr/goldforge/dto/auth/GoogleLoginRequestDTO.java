package com.isaacggr.goldforge.dto.auth;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Size;

public record GoogleLoginRequestDTO(
        @Schema(description = "ID Token (JWT assinado) emitido pelo Google Identity Services após consentimento do usuário", example = "eyJhbGciOiJSUzI1NiIs...")
        @Size(max = 4096, message = "O ID token excede o tamanho máximo permitido")
        String idToken,

        @Schema(description = "Access Token OAuth 2.0 emitido pelo Google Identity Services (ex: useGoogleLogin)", example = "ya29.a0...")
        @Size(max = 4096, message = "O access token excede o tamanho máximo permitido")
        String accessToken
) {
    public GoogleLoginRequestDTO(String idToken) {
        this(idToken, null);
    }

    @AssertTrue(message = "Informe o ID token ou access token do Google")
    @Schema(hidden = true)
    public boolean isTokenProvided() {
        return hasText(idToken) || hasText(accessToken);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
