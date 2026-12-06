package com.isaacggr.goldforge.dto.library;

import com.isaacggr.goldforge.domain.enums.LibraryProgressStatus;

import java.time.LocalDateTime;
import java.util.UUID;

public record LibraryProgressResponseDTO(
        UUID itemId,
        LibraryProgressStatus status,
        LocalDateTime updatedAt
) {}
