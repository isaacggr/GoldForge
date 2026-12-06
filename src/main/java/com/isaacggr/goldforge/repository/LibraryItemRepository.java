package com.isaacggr.goldforge.repository;

import com.isaacggr.goldforge.domain.entity.LibraryItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface LibraryItemRepository extends JpaRepository<LibraryItem, UUID> {

    List<LibraryItem> findByActiveTrueOrderByDisplayOrderAscTitleAsc();

    Optional<LibraryItem> findByIdAndActiveTrue(UUID id);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE LibraryItem i SET i.clickCount = i.clickCount + 1, i.updatedAt = :now WHERE i.id = :id AND i.active = true")
    int incrementClickCount(@Param("id") UUID id, @Param("now") LocalDateTime now);
}
