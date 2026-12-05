package com.isaacggr.goldforge.dto.auth;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LoginRequestDTO(
        @Schema(description = "E-mail cadastrado", example = "isaac@exemplo.com")
        @NotBlank(message = "O e-mail é obrigatório")
        @Email(message = "Formato de e-mail inválido")
        @Size(max = 80, message = "O e-mail deve ter no máximo 80 caracteres")
        String email,

        @Schema(description = "Senha da conta", example = "SenhaForte123")
        @NotBlank(message = "A senha é obrigatória")
        @Size(max = 128, message = "A senha deve ter no máximo 128 caracteres")
        String password
) {}
