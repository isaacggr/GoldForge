package com.isaacggr.goldforge.dto.library;

import com.isaacggr.goldforge.domain.enums.LibraryProgressStatus;
import jakarta.validation.constraints.NotNull;

public record LibraryProgressUpdateDTO(
        @NotNull(message = "O status de leitura é obrigatório.")
        LibraryProgressStatus status
) {}
