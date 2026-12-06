package com.isaacggr.goldforge.domain.entity;

import com.isaacggr.goldforge.domain.AppTime;
import com.isaacggr.goldforge.domain.enums.LibraryProgressStatus;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "user_library_progress", uniqueConstraints = {
        @UniqueConstraint(name = "uk_user_library_progress_user_item", columnNames = {"user_id", "library_item_id"})
}, indexes = {
        @Index(name = "idx_user_library_progress_user", columnList = "user_id")
})
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserLibraryProgress {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "library_item_id", nullable = false, updatable = false)
    private LibraryItem libraryItem;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private LibraryProgressStatus status;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    public UserLibraryProgress(User user, LibraryItem libraryItem, LibraryProgressStatus status) {
        this.user = user;
        this.libraryItem = libraryItem;
        this.status = status;
        this.updatedAt = AppTime.now();
    }

    public void updateStatus(LibraryProgressStatus status) {
        this.status = status;
        this.updatedAt = AppTime.now();
    }

    @PrePersist
    @PreUpdate
    protected void touch() {
        this.updatedAt = AppTime.now();
    }
}
