package com.isaacggr.goldforge.repository;

import com.isaacggr.goldforge.domain.entity.InstallmentGroup;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface InstallmentGroupRepository extends JpaRepository<InstallmentGroup, UUID> {

    @EntityGraph(attributePaths = {"bills"})
    Optional<InstallmentGroup> findByIdAndUserId(UUID id, UUID userId);

    // Paginação real no SQL (LIMIT/OFFSET) sem HHH90003004; bills são hidratadas em lote via @BatchSize na transação
    @Query("""
        SELECT ig FROM InstallmentGroup ig
        WHERE ig.user.id = :userId
        ORDER BY ig.startDate DESC, ig.createdAt DESC
    """)
    Page<InstallmentGroup> findByUserId(@Param("userId") UUID userId, Pageable pageable);

    @EntityGraph(attributePaths = {"bills"})
    @Query("""
        SELECT ig FROM InstallmentGroup ig
        WHERE ig.user.id = :userId
        ORDER BY ig.startDate DESC, ig.createdAt DESC
    """)
    List<InstallmentGroup> findByUserId(@Param("userId") UUID userId);
}
