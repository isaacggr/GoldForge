package com.isaacggr.goldforge.domain.entity;

import com.isaacggr.goldforge.domain.AppTime;
import com.isaacggr.goldforge.domain.enums.LibraryItemType;
import com.isaacggr.goldforge.domain.enums.LibraryTrack;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "library_items", uniqueConstraints = {
        @UniqueConstraint(name = "uk_library_items_slug", columnNames = {"slug"})
}, indexes = {
        @Index(name = "idx_library_items_active_order", columnList = "active, display_order")
})
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LibraryItem {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(nullable = false, updatable = false)
    private UUID id;

    @Column(nullable = false, length = 80)
    private String slug;

    @Column(nullable = false, length = 150)
    private String title;

    @Column(nullable = false, length = 120)
    private String author;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private LibraryTrack track;

    @Enumerated(EnumType.STRING)
    @Column(name = "item_type", nullable = false, length = 20)
    private LibraryItemType itemType = LibraryItemType.BOOK;

    @Column(name = "recommended_level", nullable = false)
    private int recommendedLevel = 1;

    @Column(nullable = false, length = 500)
    private String summary;

    @Column(name = "key_takeaways", nullable = false, length = 600)
    private String keyTakeaways;

    @Column(name = "affiliate_url", nullable = false, length = 500)
    private String affiliateUrl;

    @Column(name = "badge_label", length = 40)
    private String badgeLabel;

    @Column(name = "accent_color", nullable = false, length = 20)
    private String accentColor = "amber";

    @Column(name = "display_order", nullable = false)
    private int displayOrder = 0;

    @Column(name = "click_count", nullable = false)
    private long clickCount = 0L;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    public LibraryItem(
            String slug,
            String title,
            String author,
            LibraryTrack track,
            LibraryItemType itemType,
            int recommendedLevel,
            String summary,
            String keyTakeaways,
            String affiliateUrl,
            String badgeLabel,
            String accentColor,
            int displayOrder
    ) {
        this.slug = slug;
        this.title = title;
        this.author = author;
        this.track = track;
        this.itemType = itemType != null ? itemType : LibraryItemType.BOOK;
        this.recommendedLevel = Math.max(1, recommendedLevel);
        this.summary = summary;
        this.keyTakeaways = keyTakeaways;
        this.affiliateUrl = affiliateUrl;
        this.badgeLabel = badgeLabel;
        this.accentColor = accentColor != null ? accentColor : "amber";
        this.displayOrder = displayOrder;
        this.clickCount = 0L;
        this.active = true;
        LocalDateTime now = AppTime.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = AppTime.now();
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        this.updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = AppTime.now();
    }

    public List<String> getKeyTakeawaysList() {
        if (this.keyTakeaways == null || this.keyTakeaways.isBlank()) {
            return List.of();
        }
        return Arrays.stream(this.keyTakeaways.split("\\|"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }
}
