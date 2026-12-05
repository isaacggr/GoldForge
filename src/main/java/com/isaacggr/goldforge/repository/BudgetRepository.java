package com.isaacggr.goldforge.repository;

import com.isaacggr.goldforge.domain.entity.Budget;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BudgetRepository extends JpaRepository<Budget, UUID> {

    // 🔍 Buscar por ID e ID do Usuário (Prevenção estrita de IDOR)
    Optional<Budget> findByIdAndUserId(UUID id, UUID userId);

    // 📅 Listar todos os orçamentos concretos do usuário para um determinado mês e ano
    List<Budget> findByUserIdAndMonthAndYear(UUID userId, int month, int year);

    // 📦 Exportação completa de orçamentos do usuário (LGPD - Portabilidade)
    List<Budget> findByUserIdOrderByYearDescMonthDescCategoryAsc(UUID userId);

    // 🔁 Buscar orçamentos concretos do período + orçamentos recorrentes vigentes iniciados antes do período
    @Query("""
            SELECT b FROM Budget b
            WHERE b.user.id = :userId
              AND (
                (b.year = :year AND b.month = :month)
                OR (
                  b.recurring = true
                  AND (b.year * 12 + b.month) < :targetPeriod
                  AND (
                    b.recurrenceEndYear IS NULL
                    OR (b.recurrenceEndYear * 12 + b.recurrenceEndMonth) >= :targetPeriod
                  )
                )
              )
            """)
    List<Budget> findActiveCandidatesForPeriod(
            @Param("userId") UUID userId,
            @Param("month") int month,
            @Param("year") int year,
            @Param("targetPeriod") int targetPeriod
    );

    // 🔁 Buscar orçamentos vigentes de uma categoria específica para um período (mais recente primeiro)
    @Query("""
            SELECT b FROM Budget b
            WHERE b.user.id = :userId
              AND b.category = :category
              AND (
                (b.year = :year AND b.month = :month)
                OR (
                  b.recurring = true
                  AND (b.year * 12 + b.month) < :targetPeriod
                  AND (
                    b.recurrenceEndYear IS NULL
                    OR (b.recurrenceEndYear * 12 + b.recurrenceEndMonth) >= :targetPeriod
                  )
                )
              )
            ORDER BY (b.year * 12 + b.month) DESC
            """)
    List<Budget> findActiveCandidatesForCategoryAndPeriod(
            @Param("userId") UUID userId,
            @Param("category") String category,
            @Param("month") int month,
            @Param("year") int year,
            @Param("targetPeriod") int targetPeriod
    );

    // 📅 Buscar futuros orçamentos concretos da mesma categoria para limitar fim da recorrência sem sobreposição
    @Query("""
            SELECT b FROM Budget b
            WHERE b.user.id = :userId
              AND b.category = :category
              AND (b.year * 12 + b.month) > :afterPeriod
              AND (:excludeId IS NULL OR b.id <> :excludeId)
            ORDER BY (b.year * 12 + b.month) ASC
            """)
    List<Budget> findFutureBudgetsForCategory(
            @Param("userId") UUID userId,
            @Param("category") String category,
            @Param("afterPeriod") int afterPeriod,
            @Param("excludeId") UUID excludeId
    );

    // 🔒 Verificar se já existe orçamento concreto para a mesma categoria no mesmo mês/ano
    boolean existsByUserIdAndCategoryAndMonthAndYear(
            UUID userId,
            String category,
            int month,
            int year
    );

    // 🔒 Verificar conflito de unicidade ao atualizar orçamento (ignorando o próprio ID)
    boolean existsByUserIdAndCategoryAndMonthAndYearAndIdNot(
            UUID userId,
            String category,
            int month,
            int year,
            UUID id
    );

    Optional<Budget> findByUserIdAndCategoryAndMonthAndYear(
            UUID userId,
            String category,
            int month,
            int year
    );

    @Query("SELECT DISTINCT b.category FROM Budget b WHERE b.user.id = :userId ORDER BY b.category ASC")
    List<String> findDistinctCategoriesByUserId(@Param("userId") UUID userId);
}
