package com.isaacggr.goldforge.dto.user;

import com.isaacggr.goldforge.domain.enums.LibraryProgressStatus;
import com.isaacggr.goldforge.dto.bill.BillResponseDTO;
import com.isaacggr.goldforge.dto.budget.BudgetResponseDTO;
import com.isaacggr.goldforge.dto.gamification.GameProfileResponseDTO;
import com.isaacggr.goldforge.dto.goal.GoalContributionResponseDTO;
import com.isaacggr.goldforge.dto.goal.GoalResponseDTO;
import com.isaacggr.goldforge.dto.installment.InstallmentGroupResponseDTO;
import com.isaacggr.goldforge.dto.notification.NotificationPreferenceResponseDTO;
import com.isaacggr.goldforge.dto.transaction.TransactionResponseDTO;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Schema(description = "Pacote consolidado de portabilidade de dados do usuário autenticado (LGPD)")
public record UserDataExportDTO(
        LocalDateTime exportedAt,
        UserResponseDTO profile,
        GameProfileResponseDTO gameProfile,
        NotificationPreferenceResponseDTO notificationPreferences,
        List<TransactionResponseDTO> transactions,
        List<BudgetResponseDTO> budgets,
        List<GoalResponseDTO> goals,
        List<GoalContributionResponseDTO> goalContributions,
        List<BillResponseDTO> bills,
        List<InstallmentGroupResponseDTO> installmentGroups,
        List<LibraryProgressExportDTO> libraryProgress
) {
    public record LibraryProgressExportDTO(
            UUID itemId,
            String slug,
            String title,
            LibraryProgressStatus status,
            LocalDateTime updatedAt
    ) {}
}
