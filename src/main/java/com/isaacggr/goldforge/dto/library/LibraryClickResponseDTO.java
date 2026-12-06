package com.isaacggr.goldforge.dto.library;

import java.util.UUID;

public record LibraryClickResponseDTO(
        UUID itemId,
        String redirectUrl
) {}
