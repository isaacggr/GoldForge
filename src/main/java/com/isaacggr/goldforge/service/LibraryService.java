package com.isaacggr.goldforge.service;

import com.isaacggr.goldforge.domain.AppTime;
import com.isaacggr.goldforge.domain.entity.LibraryItem;
import com.isaacggr.goldforge.domain.entity.User;
import com.isaacggr.goldforge.domain.entity.UserGameProfile;
import com.isaacggr.goldforge.domain.entity.UserLibraryProgress;
import com.isaacggr.goldforge.domain.enums.LibraryProgressStatus;
import com.isaacggr.goldforge.dto.library.LibraryClickResponseDTO;
import com.isaacggr.goldforge.dto.library.LibraryItemResponseDTO;
import com.isaacggr.goldforge.dto.library.LibraryProgressResponseDTO;
import com.isaacggr.goldforge.exception.NotFoundException;
import com.isaacggr.goldforge.repository.LibraryItemRepository;
import com.isaacggr.goldforge.repository.UserGameProfileRepository;
import com.isaacggr.goldforge.repository.UserLibraryProgressRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class LibraryService {

    private final LibraryItemRepository libraryItemRepository;
    private final UserLibraryProgressRepository progressRepository;
    private final UserGameProfileRepository gameProfileRepository;
    private final String amazonAffiliateTag;

    public LibraryService(
            LibraryItemRepository libraryItemRepository,
            UserLibraryProgressRepository progressRepository,
            UserGameProfileRepository gameProfileRepository,
            @Value("${app.library.amazon-affiliate-tag:}") String amazonAffiliateTag
    ) {
        this.libraryItemRepository = libraryItemRepository;
        this.progressRepository = progressRepository;
        this.gameProfileRepository = gameProfileRepository;
        this.amazonAffiliateTag = amazonAffiliateTag != null ? amazonAffiliateTag.trim() : "";
    }

    @Transactional(readOnly = true)
    public List<LibraryItemResponseDTO> listCatalog(User user) {
        int currentLevel = gameProfileRepository.findByUserId(user.getId())
                .map(UserGameProfile::getCurrentLevel)
                .orElse(1);

        Map<UUID, LibraryProgressStatus> progressByItem = progressRepository.findByUserId(user.getId())
                .stream()
                .collect(Collectors.toMap(
                        p -> p.getLibraryItem().getId(),
                        UserLibraryProgress::getStatus,
                        (existing, replacement) -> replacement
                ));

        return libraryItemRepository.findByActiveTrueOrderByDisplayOrderAscTitleAsc()
                .stream()
                .map(item -> new LibraryItemResponseDTO(
                        item.getId(),
                        item.getSlug(),
                        item.getTitle(),
                        item.getAuthor(),
                        item.getTrack(),
                        item.getItemType(),
                        item.getRecommendedLevel(),
                        item.getSummary(),
                        item.getKeyTakeawaysList(),
                        buildAffiliateUrl(item.getAffiliateUrl()),
                        item.getBadgeLabel(),
                        item.getAccentColor(),
                        progressByItem.getOrDefault(item.getId(), LibraryProgressStatus.NONE),
                        item.getRecommendedLevel() <= currentLevel
                ))
                .toList();
    }

    @Transactional
    public LibraryProgressResponseDTO updateProgress(User user, UUID itemId, LibraryProgressStatus status) {
        LibraryItem item = libraryItemRepository.findByIdAndActiveTrue(itemId)
                .orElseThrow(() -> new NotFoundException("Item da biblioteca não encontrado."));

        Optional<UserLibraryProgress> existing = progressRepository.findByUserIdAndLibraryItemId(user.getId(), itemId);
        LocalDateTime now = AppTime.now();

        if (status == LibraryProgressStatus.NONE) {
            existing.ifPresent(progressRepository::delete);
            return new LibraryProgressResponseDTO(itemId, LibraryProgressStatus.NONE, now);
        }

        UserLibraryProgress progress;
        if (existing.isPresent()) {
            progress = existing.get();
            progress.updateStatus(status);
        } else {
            progress = new UserLibraryProgress(user, item, status);
        }
        UserLibraryProgress saved = progressRepository.save(progress);
        return new LibraryProgressResponseDTO(itemId, saved.getStatus(), saved.getUpdatedAt());
    }

    @Transactional
    public LibraryClickResponseDTO registerClick(UUID itemId) {
        LibraryItem item = libraryItemRepository.findByIdAndActiveTrue(itemId)
                .orElseThrow(() -> new NotFoundException("Item da biblioteca não encontrado."));

        libraryItemRepository.incrementClickCount(itemId, AppTime.now());
        return new LibraryClickResponseDTO(item.getId(), buildAffiliateUrl(item.getAffiliateUrl()));
    }

    String buildAffiliateUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return "";
        }
        if (amazonAffiliateTag.isEmpty()) {
            return rawUrl;
        }
        try {
            URI uri = URI.create(rawUrl);
            String host = uri.getHost() != null ? uri.getHost().toLowerCase(Locale.ROOT) : "";
            boolean isAmazon = host.equals("amazon.com.br") || host.endsWith(".amazon.com.br")
                    || host.equals("amazon.com") || host.endsWith(".amazon.com");
            if (!isAmazon) {
                return rawUrl;
            }
            String query = uri.getRawQuery();
            if (query != null && (query.startsWith("tag=") || query.contains("&tag="))) {
                return rawUrl;
            }
            String separator = rawUrl.contains("?") ? "&" : "?";
            return rawUrl + separator + "tag=" + URLEncoder.encode(amazonAffiliateTag, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ignored) {
            return rawUrl;
        }
    }
}
