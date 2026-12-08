package com.isaacggr.goldforge.dto.auth;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ResendCodeRequestDTO(

        @Schema(description = "E-mail da conta pendente de ativação", example = "usuario@example.com")
        @NotBlank(message = "O e-mail é obrigatório")
        @Email(message = "Formato de e-mail inválido")
        @Size(max = 80, message = "O e-mail deve ter no máximo 80 caracteres")
        String email
) {}
