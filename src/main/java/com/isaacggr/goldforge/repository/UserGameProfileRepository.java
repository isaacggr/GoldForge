package com.isaacggr.goldforge.repository;

import com.isaacggr.goldforge.domain.entity.UserGameProfile;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface UserGameProfileRepository extends JpaRepository<UserGameProfile, UUID> {

    Optional<UserGameProfile> findByUserId(UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM UserGameProfile p WHERE p.user.id = :userId")
    Optional<UserGameProfile> findByUserIdForUpdate(@Param("userId") UUID userId);

    boolean existsByUserId(UUID userId);
}
