package com.isaacggr.goldforge.service;

import com.isaacggr.goldforge.domain.AppTime;
import com.isaacggr.goldforge.domain.entity.User;
import com.isaacggr.goldforge.dto.bill.BillResponseDTO;
import com.isaacggr.goldforge.dto.budget.BudgetResponseDTO;
import com.isaacggr.goldforge.dto.goal.GoalResponseDTO;
import com.isaacggr.goldforge.dto.installment.InstallmentGroupResponseDTO;
import com.isaacggr.goldforge.dto.transaction.TransactionResponseDTO;
import com.isaacggr.goldforge.dto.user.UserDataExportDTO;
import com.isaacggr.goldforge.dto.user.UserResponseDTO;
import com.isaacggr.goldforge.exception.NotFoundException;
import com.isaacggr.goldforge.repository.BillRepository;
import com.isaacggr.goldforge.repository.BudgetRepository;
import com.isaacggr.goldforge.repository.GoalRepository;
import com.isaacggr.goldforge.repository.InstallmentGroupRepository;
import com.isaacggr.goldforge.repository.TransactionRepository;
import com.isaacggr.goldforge.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Consolida os dados pessoais e financeiros do usuário autenticado para exercício
 * do direito à portabilidade previsto na LGPD (Art. 18, V).
 */
@Service
public class UserDataExportService {

    private final UserRepository userRepository;
    private final TransactionRepository transactionRepository;
    private final BudgetRepository budgetRepository;
    private final GoalRepository goalRepository;
    private final BillRepository billRepository;
    private final InstallmentGroupRepository installmentGroupRepository;

    public UserDataExportService(
            UserRepository userRepository,
            TransactionRepository transactionRepository,
            BudgetRepository budgetRepository,
            GoalRepository goalRepository,
            BillRepository billRepository,
            InstallmentGroupRepository installmentGroupRepository
    ) {
        this.userRepository = userRepository;
        this.transactionRepository = transactionRepository;
        this.budgetRepository = budgetRepository;
        this.goalRepository = goalRepository;
        this.billRepository = billRepository;
        this.installmentGroupRepository = installmentGroupRepository;
    }

    @Transactional(readOnly = true)
    public UserDataExportDTO exportUserData(UUID userId) {
        User user = userRepository.findByIdAndDeletedFalse(userId)
                .orElseThrow(() -> new NotFoundException("Usuário não encontrado"));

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

        return new UserDataExportDTO(
                AppTime.now(),
                UserResponseDTO.fromEntity(user),
                transactions,
                budgets,
                goals,
                bills,
                installmentGroups
        );
    }
}
