package com.isaacggr.goldforge.dto.user;

import com.isaacggr.goldforge.dto.bill.BillResponseDTO;
import com.isaacggr.goldforge.dto.budget.BudgetResponseDTO;
import com.isaacggr.goldforge.dto.goal.GoalResponseDTO;
import com.isaacggr.goldforge.dto.installment.InstallmentGroupResponseDTO;
import com.isaacggr.goldforge.dto.transaction.TransactionResponseDTO;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

@Schema(description = "Pacote consolidado de portabilidade de dados do usuário autenticado (LGPD)")
public record UserDataExportDTO(
        LocalDateTime exportedAt,
        UserResponseDTO profile,
        List<TransactionResponseDTO> transactions,
        List<BudgetResponseDTO> budgets,
        List<GoalResponseDTO> goals,
        List<BillResponseDTO> bills,
        List<InstallmentGroupResponseDTO> installmentGroups
) {}
