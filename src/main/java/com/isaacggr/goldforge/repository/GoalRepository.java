package com.isaacggr.goldforge.repository;

import com.isaacggr.goldforge.domain.entity.Goal;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface GoalRepository extends JpaRepository<Goal, UUID> {

    Optional<Goal> findByIdAndUserId(UUID id, UUID userId);

    List<Goal> findByUserIdOrderByPrimaryDescCreatedAtDesc(UUID userId);

    Optional<Goal> findByUserIdAndPrimaryTrue(UUID userId);

    Optional<Goal> findFirstByUserIdAndIdNotOrderByCreatedAtDesc(UUID userId, UUID excludedGoalId);

    @Query("SELECT COALESCE(SUM(g.currentAmount), 0) FROM Goal g WHERE g.user.id = :userId")
    BigDecimal sumCurrentAmountByUserId(@Param("userId") UUID userId);
}
