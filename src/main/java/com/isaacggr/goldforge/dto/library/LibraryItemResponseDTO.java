package com.isaacggr.goldforge.dto.library;

import com.isaacggr.goldforge.domain.enums.LibraryItemType;
import com.isaacggr.goldforge.domain.enums.LibraryProgressStatus;
import com.isaacggr.goldforge.domain.enums.LibraryTrack;

import java.util.List;
import java.util.UUID;

public record LibraryItemResponseDTO(
        UUID id,
        String slug,
        String title,
        String author,
        LibraryTrack track,
        LibraryItemType itemType,
        int recommendedLevel,
        String summary,
        List<String> keyTakeaways,
        String affiliateUrl,
        String badgeLabel,
        String accentColor,
        LibraryProgressStatus userStatus,
        boolean recommendedForCurrentLevel
) {}
