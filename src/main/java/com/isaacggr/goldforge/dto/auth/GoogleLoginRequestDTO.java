package com.isaacggr.goldforge.dto.auth;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;

public record GoogleLoginRequestDTO(
        @Schema(description = "ID Token (JWT assinado) emitido pelo Google Identity Services após consentimento do usuário", example = "eyJhbGciOiJSUzI1NiIs...")
        String idToken,
        @Schema(description = "Access Token OAuth 2.0 emitido pelo Google Identity Services (ex: useGoogleLogin)", example = "ya29.a0...")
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
