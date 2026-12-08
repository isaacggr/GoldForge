package com.isaacggr.goldforge.dto.auth;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record VerifyEmailRequestDTO(

        @Schema(description = "E-mail cadastrado do usuário", example = "usuario@example.com")
        @NotBlank(message = "O e-mail é obrigatório")
        @Email(message = "Formato de e-mail inválido")
        @Size(max = 80, message = "O e-mail deve ter no máximo 80 caracteres")
        String email,

        @Schema(description = "Código de ativação de 6 dígitos recebido por e-mail", example = "123456")
        @NotBlank(message = "O código de verificação é obrigatório")
        @Pattern(regexp = "^\\d{6}$", message = "O código deve conter exatamente 6 dígitos numéricos")
        String code
) {}

