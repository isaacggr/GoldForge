package com.isaacggr.goldforge.service;

import com.isaacggr.goldforge.domain.entity.Goal;
import com.isaacggr.goldforge.domain.entity.GoalContribution;
import com.isaacggr.goldforge.domain.entity.Transaction;
import com.isaacggr.goldforge.domain.entity.User;
import com.isaacggr.goldforge.domain.enums.GoalContributionType;
import com.isaacggr.goldforge.domain.enums.GoalStatus;
import com.isaacggr.goldforge.domain.enums.TransactionType;
import com.isaacggr.goldforge.dto.goal.GoalContributionCreateDTO;
import com.isaacggr.goldforge.dto.goal.GoalContributionResponseDTO;
import com.isaacggr.goldforge.dto.goal.GoalCreateDTO;
import com.isaacggr.goldforge.dto.goal.GoalResponseDTO;
import com.isaacggr.goldforge.dto.goal.GoalUpdateDTO;
import com.isaacggr.goldforge.dto.goal.GoalWithdrawRequestDTO;
import com.isaacggr.goldforge.exception.ConflictException;
import com.isaacggr.goldforge.exception.NotFoundException;
import com.isaacggr.goldforge.repository.GoalContributionRepository;
import com.isaacggr.goldforge.repository.GoalRepository;
import com.isaacggr.goldforge.repository.TransactionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@Transactional
public class GoalService {

    private final GoalRepository goalRepository;
    private final GoalContributionRepository goalContributionRepository;
    private final NotificationService notificationService;
    private final GamificationService gamificationService;
    private final TransactionService transactionService;
    private final TransactionRepository transactionRepository;

    public GoalService(
            GoalRepository goalRepository,
            GoalContributionRepository goalContributionRepository,
            NotificationService notificationService,
            GamificationService gamificationService,
            TransactionService transactionService,
            TransactionRepository transactionRepository
    ) {
        this.goalRepository = goalRepository;
        this.goalContributionRepository = goalContributionRepository;
        this.notificationService = notificationService;
        this.gamificationService = gamificationService;
        this.transactionService = transactionService;
        this.transactionRepository = transactionRepository;
    }

    /**
     * Cria nova meta financeira; por padrão já define a recém-criada como principal (primary = true),
     * desmarcando a anterior na mesma transação. Se houver saldo inicial (> 0), registra o 1º aporte.
     */
    public GoalResponseDTO create(User user, GoalCreateDTO dto) {
        if (user == null || !user.isActive()) {
            throw new NotFoundException("Usuário não encontrado");
        }

        boolean shouldBePrimary = (dto.primary() == null) || dto.primary();
        if (shouldBePrimary) {
            clearCurrentPrimaryGoal(user.getId(), null);
        }

        Goal goal = new Goal(
                user,
                dto.title(),
                dto.description(),
                dto.targetAmount(),
                dto.deadline(),
                shouldBePrimary
        );
        Goal savedGoal = goalRepository.save(goal);

        if (dto.initialAmount() != null && dto.initialAmount().compareTo(BigDecimal.ZERO) > 0) {
            savedGoal.applyContribution(dto.initialAmount());

            LocalDate initialDate = LocalDate.now(GoalContribution.DEFAULT_ZONE);
            GoalContribution contribution = new GoalContribution(
                    savedGoal,
                    dto.initialAmount(),
                    initialDate,
                    "Saldo inicial pré-existente",
                    GoalContributionType.CONTRIBUTION,
                    null
            );
            goalContributionRepository.save(contribution);

            savedGoal = goalRepository.save(savedGoal);
            notifyAndRewardGoalProgress(savedGoal);
        } else if (savedGoal.isCompleted()) {
            notificationService.notifyGoalCompleted(savedGoal.getUser(), savedGoal);
        }

        return GoalResponseDTO.fromEntity(savedGoal);
    }

    @Transactional(readOnly = true)
    public List<GoalResponseDTO> listAll(UUID userId) {
        return goalRepository.findByUserIdOrderByPrimaryDescCreatedAtDesc(userId)
                .stream()
                .map(GoalResponseDTO::fromEntity)
                .toList();
    }

    @Transactional(readOnly = true)
    public Optional<GoalResponseDTO> findPrimary(UUID userId) {
        return goalRepository.findByUserIdAndPrimaryTrue(userId)
                .map(GoalResponseDTO::fromEntity);
    }

    @Transactional(readOnly = true)
    public GoalResponseDTO findById(UUID goalId, UUID userId) {
        return GoalResponseDTO.fromEntity(findOwnedGoal(goalId, userId));
    }

    public GoalResponseDTO update(UUID goalId, UUID userId, GoalUpdateDTO dto) {
        Goal goal = findOwnedGoal(goalId, userId);

        boolean targetPrimary = (dto.primary() != null) ? dto.primary() : goal.isPrimary();
        if (targetPrimary && !goal.isPrimary()) {
            clearCurrentPrimaryGoal(userId, goalId);
        }

        goal.update(dto.title(), dto.description(), dto.targetAmount(), dto.deadline(), targetPrimary);
        Goal saved = goalRepository.save(goal);
        if (saved.isCompleted()) {
            notificationService.notifyGoalCompleted(saved.getUser(), saved);
        }
        return GoalResponseDTO.fromEntity(saved);
    }

    public GoalResponseDTO setAsPrimary(UUID goalId, UUID userId) {
        Goal goal = findOwnedGoal(goalId, userId);

        if (!goal.isPrimary()) {
            clearCurrentPrimaryGoal(userId, goalId);
            goal.markAsPrimary();
            goal = goalRepository.save(goal);
        }

        return GoalResponseDTO.fromEntity(goal);
    }

    public void delete(UUID goalId, UUID userId) {
        Goal goal = findOwnedGoal(goalId, userId);
        boolean wasPrimary = goal.isPrimary();

        // 1. Busca todas as movimentações financeiras geradas por esta meta
        List<Transaction> linkedTransactions = transactionRepository.findByGoalId(goalId);

        // 2. Desvincula e remove as contribuições registradas na meta
        List<GoalContribution> contributions = goalContributionRepository.findByGoalIdOrderByContributionDateDescCreatedAtDesc(goalId);
        for (GoalContribution contribution : contributions) {
            contribution.attachTransaction(null);
        }
        goalContributionRepository.deleteAll(contributions);
        goalContributionRepository.flush();

        // 3. Exclui definitivamente as transações vinculadas (revertendo SAVINGS e restaurando o saldo do mês)
        if (!linkedTransactions.isEmpty()) {
            transactionRepository.deleteAll(linkedTransactions);
            transactionRepository.flush();
        }

        // 4. Remove a meta
        goalRepository.delete(goal);

        if (wasPrimary) {
            goalRepository.findFirstByUserIdAndIdNotOrderByCreatedAtDesc(userId, goalId)
                    .ifPresent(nextPrimary -> {
                        nextPrimary.markAsPrimary();
                        goalRepository.save(nextPrimary);
                    });
        }
    }

    public GoalContributionResponseDTO addContribution(UUID goalId, UUID userId, GoalContributionCreateDTO dto) {
        Goal goal = findOwnedGoal(goalId, userId);

        if (goal.getStatus() == GoalStatus.REALIZED) {
            throw new ConflictException(
                    "Esta meta já foi realizada. Aumente o valor alvo ou crie uma nova meta para registrar novos aportes."
            );
        }

        LocalDate effectiveDate = (dto.contributionDate() != null)
                ? dto.contributionDate()
                : LocalDate.now(GoalContribution.DEFAULT_ZONE);

        Transaction tx = transactionService.create(
                goal.getUser(),
                dto.amount(),
                TransactionType.SAVINGS,
                "METAS",
                effectiveDate,
                "Aporte: " + goal.getTitle(),
                null,
                null,
                null,
                goal,
                null
        );

        GoalContribution contribution = new GoalContribution(
                goal,
                dto.amount(),
                effectiveDate,
                dto.note(),
                GoalContributionType.CONTRIBUTION,
                tx
        );
        goal.applyContribution(contribution.getAmount());

        GoalContribution savedContribution = goalContributionRepository.save(contribution);
        tx.setGoalContributionId(savedContribution.getId());
        Goal savedGoal = goalRepository.save(goal);

        notifyAndRewardGoalProgress(savedGoal);

        return GoalContributionResponseDTO.fromEntityWithGoal(savedContribution, savedGoal);
    }

    public GoalContributionResponseDTO withdraw(UUID goalId, UUID userId, GoalWithdrawRequestDTO dto) {
        Goal goal = findOwnedGoal(goalId, userId);

        if (dto.amount() == null || dto.amount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new ConflictException("Valor do saque deve ser maior que zero");
        }

        if (goal.getCurrentAmount().compareTo(dto.amount()) < 0) {
            throw new ConflictException("Saldo insuficiente na meta para realizar o saque");
        }

        LocalDate effectiveDate = (dto.withdrawalDate() != null)
                ? dto.withdrawalDate()
                : LocalDate.now(GoalContribution.DEFAULT_ZONE);

        Transaction tx = transactionService.create(
                goal.getUser(),
                dto.amount(),
                TransactionType.INCOME,
                "RESGATE DE META",
                effectiveDate,
                "Resgate: " + goal.getTitle(),
                null,
                null,
                null,
                goal,
                null
        );

        GoalContribution withdrawal = new GoalContribution(
                goal,
                dto.amount(),
                effectiveDate,
                dto.note(),
                GoalContributionType.WITHDRAWAL,
                tx
        );
        boolean wasCompletedBeforeWithdrawal = goal.isCompleted();
        goal.applyWithdrawal(withdrawal.getAmount());
        boolean isZeroRemaining = goal.getCurrentAmount().compareTo(BigDecimal.ZERO) == 0;

        if (Boolean.TRUE.equals(dto.realizeGoal())) {
            if (!wasCompletedBeforeWithdrawal && !isZeroRemaining) {
                throw new ConflictException("Apenas metas concluídas ou com resgate total podem ser marcadas como realizadas");
            }
            goal.markAsRealized();
        } else if (isZeroRemaining && wasCompletedBeforeWithdrawal) {
            goal.markAsRealized();
        }

        GoalContribution savedWithdrawal = goalContributionRepository.save(withdrawal);
        tx.setGoalContributionId(savedWithdrawal.getId());
        Goal savedGoal = goalRepository.save(goal);

        return GoalContributionResponseDTO.fromEntityWithGoal(savedWithdrawal, savedGoal);
    }

    @Transactional(readOnly = true)
    public List<GoalContributionResponseDTO> listContributions(UUID goalId, UUID userId) {
        findOwnedGoal(goalId, userId);
        return goalContributionRepository.findByGoalIdOrderByContributionDateDescCreatedAtDesc(goalId)
                .stream()
                .map(GoalContributionResponseDTO::fromEntity)
                .toList();
    }

    public void deleteContribution(UUID goalId, UUID contributionId, UUID userId) {
        GoalContribution contribution = goalContributionRepository
                .findByIdAndGoalIdAndGoalUserId(contributionId, goalId, userId)
                .orElseThrow(() -> new NotFoundException("Aporte não encontrado"));

        Goal goal = contribution.getGoal();
        if (contribution.getType() == GoalContributionType.WITHDRAWAL) {
            goal.revertWithdrawal(contribution.getAmount());
        } else {
            goal.revertContribution(contribution.getAmount());
        }

        Transaction tx = contribution.getTransaction();
        goalContributionRepository.delete(contribution);
        goalRepository.save(goal);

        if (tx != null) {
            transactionRepository.delete(tx);
        }
    }

    private void notifyAndRewardGoalProgress(Goal savedGoal) {
        BigDecimal totalFromRepo = goalRepository.sumCurrentAmountByUserId(savedGoal.getUser().getId());
        BigDecimal totalSavedInGoals = (totalFromRepo != null && totalFromRepo.compareTo(savedGoal.getCurrentAmount()) >= 0)
                ? totalFromRepo
                : savedGoal.getCurrentAmount();

        gamificationService.onGoalContribution(savedGoal.getUser(), totalSavedInGoals, savedGoal.isCompleted());

        if (savedGoal.isCompleted()) {
            notificationService.notifyGoalCompleted(savedGoal.getUser(), savedGoal);
        }
    }

    private Goal findOwnedGoal(UUID goalId, UUID userId) {
        return goalRepository.findByIdAndUserId(goalId, userId)
                .orElseThrow(() -> new NotFoundException("Meta financeira não encontrada"));
    }

    private void clearCurrentPrimaryGoal(UUID userId, UUID excludeGoalId) {
        List<Goal> primaryGoals = goalRepository.findAllPrimaryByUserIdForUpdate(userId);
        for (Goal currentPrimary : primaryGoals) {
            if (excludeGoalId == null || !excludeGoalId.equals(currentPrimary.getId())) {
                currentPrimary.unmarkAsPrimary();
                goalRepository.save(currentPrimary);
            }
        }
    }
}
