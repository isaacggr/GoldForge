package com.isaacggr.goldforge.service;

import com.isaacggr.goldforge.domain.AppTime;
import com.isaacggr.goldforge.domain.entity.User;
import com.isaacggr.goldforge.dto.bill.BillResponseDTO;
import com.isaacggr.goldforge.dto.budget.BudgetResponseDTO;
import com.isaacggr.goldforge.dto.gamification.GameProfileResponseDTO;
import com.isaacggr.goldforge.dto.goal.GoalContributionResponseDTO;
import com.isaacggr.goldforge.dto.goal.GoalResponseDTO;
import com.isaacggr.goldforge.dto.installment.InstallmentGroupResponseDTO;
import com.isaacggr.goldforge.dto.notification.NotificationPreferenceResponseDTO;
import com.isaacggr.goldforge.dto.transaction.TransactionResponseDTO;
import com.isaacggr.goldforge.dto.user.UserDataExportDTO;
import com.isaacggr.goldforge.dto.user.UserResponseDTO;
import com.isaacggr.goldforge.exception.NotFoundException;
import com.isaacggr.goldforge.repository.BillRepository;
import com.isaacggr.goldforge.repository.BudgetRepository;
import com.isaacggr.goldforge.repository.GoalContributionRepository;
import com.isaacggr.goldforge.repository.GoalRepository;
import com.isaacggr.goldforge.repository.InstallmentGroupRepository;
import com.isaacggr.goldforge.repository.TransactionRepository;
import com.isaacggr.goldforge.repository.UserGameProfileRepository;
import com.isaacggr.goldforge.repository.UserLibraryProgressRepository;
import com.isaacggr.goldforge.repository.UserNotificationPreferenceRepository;
import com.isaacggr.goldforge.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Consolida os dados pessoais, comportamentais e financeiros do usuário autenticado para exercício
 * do direito à portabilidade previsto na LGPD (Art. 18, V).
 */
@Service
public class UserDataExportService {

    private final UserRepository userRepository;
    private final TransactionRepository transactionRepository;
    private final BudgetRepository budgetRepository;
    private final GoalRepository goalRepository;
    private final GoalContributionRepository goalContributionRepository;
    private final BillRepository billRepository;
    private final InstallmentGroupRepository installmentGroupRepository;
    private final UserGameProfileRepository gameProfileRepository;
    private final UserLibraryProgressRepository libraryProgressRepository;
    private final UserNotificationPreferenceRepository preferenceRepository;

    public UserDataExportService(
            UserRepository userRepository,
            TransactionRepository transactionRepository,
            BudgetRepository budgetRepository,
            GoalRepository goalRepository,
            GoalContributionRepository goalContributionRepository,
            BillRepository billRepository,
            InstallmentGroupRepository installmentGroupRepository,
            UserGameProfileRepository gameProfileRepository,
            UserLibraryProgressRepository libraryProgressRepository,
            UserNotificationPreferenceRepository preferenceRepository
    ) {
        this.userRepository = userRepository;
        this.transactionRepository = transactionRepository;
        this.budgetRepository = budgetRepository;
        this.goalRepository = goalRepository;
        this.goalContributionRepository = goalContributionRepository;
        this.billRepository = billRepository;
        this.installmentGroupRepository = installmentGroupRepository;
        this.gameProfileRepository = gameProfileRepository;
        this.libraryProgressRepository = libraryProgressRepository;
        this.preferenceRepository = preferenceRepository;
    }

    @Transactional(readOnly = true)
    public UserDataExportDTO exportUserData(UUID userId) {
        User user = userRepository.findByIdAndDeletedFalse(userId)
                .orElseThrow(() -> new NotFoundException("Usuário não encontrado"));

        LocalDate today = AppTime.today();

        GameProfileResponseDTO gameProfile = gameProfileRepository.findByUserId(userId)
                .map(profile -> GameProfileResponseDTO.fromEntity(profile, today))
                .orElse(null);

        NotificationPreferenceResponseDTO notificationPreferences = preferenceRepository.findByUserId(userId)
                .map(NotificationPreferenceResponseDTO::fromEntity)
                .orElseGet(NotificationPreferenceResponseDTO::defaultValues);

        List<TransactionResponseDTO> transactions = transactionRepository
                .findByUserIdOrderByDateDescCreatedAtDesc(userId)
                .stream()
                .map(TransactionResponseDTO::fromEntity)
                .toList();

        List<BudgetResponseDTO> budgets = budgetRepository
                .findByUserIdOrderByYearDescMonthDescCategoryAsc(userId)
                .stream()
                .map(BudgetResponseDTO::fromEntity)
                .toList();

        List<GoalResponseDTO> goals = goalRepository
                .findByUserIdOrderByPrimaryDescCreatedAtDesc(userId)
                .stream()
                .map(GoalResponseDTO::fromEntity)
                .toList();

        List<GoalContributionResponseDTO> goalContributions = goalContributionRepository
                .findByGoalUserIdOrderByContributionDateDescCreatedAtDesc(userId)
                .stream()
                .map(GoalContributionResponseDTO::fromEntity)
                .toList();

        List<BillResponseDTO> bills = billRepository
                .findByUserIdOrdered(userId)
                .stream()
                .map(BillResponseDTO::fromEntity)
                .toList();

        List<InstallmentGroupResponseDTO> installmentGroups = installmentGroupRepository
                .findByUserId(userId)
                .stream()
                .map(InstallmentGroupResponseDTO::fromEntity)
                .toList();

        List<UserDataExportDTO.LibraryProgressExportDTO> libraryProgress = libraryProgressRepository
                .findByUserId(userId)
                .stream()
                .map(progress -> new UserDataExportDTO.LibraryProgressExportDTO(
                        progress.getLibraryItem().getId(),
                        progress.getLibraryItem().getSlug(),
                        progress.getLibraryItem().getTitle(),
                        progress.getStatus(),
                        progress.getUpdatedAt()
                ))
                .toList();

        return new UserDataExportDTO(
                AppTime.now(),
                UserResponseDTO.fromEntity(user),
                gameProfile,
                notificationPreferences,
                transactions,
                budgets,
                goals,
                goalContributions,
                bills,
                installmentGroups,
                libraryProgress
        );
    }
}
