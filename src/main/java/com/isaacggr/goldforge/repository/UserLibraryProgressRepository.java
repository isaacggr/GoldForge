package com.isaacggr.goldforge.repository;

import com.isaacggr.goldforge.domain.entity.UserLibraryProgress;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UserLibraryProgressRepository extends JpaRepository<UserLibraryProgress, UUID> {

    @Query("SELECT p FROM UserLibraryProgress p JOIN FETCH p.libraryItem WHERE p.user.id = :userId")
    List<UserLibraryProgress> findByUserId(@Param("userId") UUID userId);

    Optional<UserLibraryProgress> findByUserIdAndLibraryItemId(UUID userId, UUID libraryItemId);
}
