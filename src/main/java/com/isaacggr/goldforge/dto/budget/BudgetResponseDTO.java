package com.isaacggr.goldforge.dto.budget;

import com.isaacggr.goldforge.domain.entity.Budget;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.UUID;

public record BudgetResponseDTO(
        @Schema(description = "Identificador único do orçamento", example = "6fa85f64-5717-4562-b3fc-2c963f66afa6")
        UUID id,

        @Schema(description = "Categoria da despesa", example = "ALIMENTACAO")
        String category,

        @Schema(description = "Valor teto planejado", example = "800.00")
        BigDecimal amount,

        @Schema(description = "Mês de referência", example = "11")
        int month,

        @Schema(description = "Ano de referência", example = "2026")
        int year,

        @Schema(description = "Indica se o orçamento repete automaticamente todos os meses", example = "true")
        boolean recurring,

        @Schema(description = "Indica se este orçamento foi herdado de um mês anterior por recorrência", example = "false")
        boolean inherited
) {
    public static BudgetResponseDTO fromEntity(Budget budget) {
        return new BudgetResponseDTO(
                budget.getId(),
                budget.getCategory(),
                budget.getAmount(),
                budget.getMonth(),
                budget.getYear(),
                budget.isRecurring(),
                false
        );
    }

    public static BudgetResponseDTO fromEffective(Budget budget, int targetMonth, int targetYear) {
        return new BudgetResponseDTO(
                budget.getId(),
                budget.getCategory(),
                budget.getAmount(),
                targetMonth,
                targetYear,
                budget.isRecurring(),
                budget.isInheritedFor(targetMonth, targetYear)
        );
    }
}
