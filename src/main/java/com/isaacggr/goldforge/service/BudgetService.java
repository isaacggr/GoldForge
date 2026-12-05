package com.isaacggr.goldforge.service;

import com.isaacggr.goldforge.domain.AppTime;
import com.isaacggr.goldforge.domain.entity.Budget;
import com.isaacggr.goldforge.domain.entity.Transaction;
import com.isaacggr.goldforge.domain.entity.User;
import com.isaacggr.goldforge.domain.enums.TransactionType;
import com.isaacggr.goldforge.dto.budget.BudgetCreateDTO;
import com.isaacggr.goldforge.dto.budget.BudgetProgressDTO;
import com.isaacggr.goldforge.dto.budget.BudgetResponseDTO;
import com.isaacggr.goldforge.dto.budget.BudgetUpdateDTO;
import com.isaacggr.goldforge.dto.dashboard.CategoryExpenseDTO;
import com.isaacggr.goldforge.exception.BusinessException;
import com.isaacggr.goldforge.exception.ConflictException;
import com.isaacggr.goldforge.exception.NotFoundException;
import com.isaacggr.goldforge.repository.BudgetRepository;
import com.isaacggr.goldforge.repository.TransactionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.TemporalAdjusters;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@Transactional
public class BudgetService {

    private static final int MIN_YEAR = 2000;
    private static final int MAX_YEAR = 2100;

    private final BudgetRepository budgetRepository;
    private final TransactionRepository transactionRepository;
    private final BudgetAlertEvaluator budgetAlertEvaluator;

    public BudgetService(
            BudgetRepository budgetRepository,
            TransactionRepository transactionRepository,
            BudgetAlertEvaluator budgetAlertEvaluator
    ) {
        this.budgetRepository = budgetRepository;
        this.transactionRepository = transactionRepository;
        this.budgetAlertEvaluator = budgetAlertEvaluator;
    }

    // ==========================================
    // CREATE (Com validação estrita de unicidade efetiva)
    // ==========================================
    public BudgetResponseDTO create(UUID userId, User user, BudgetCreateDTO dto) {
        String normalizedCategory = Transaction.normalizeCategory(dto.category());
        int targetPeriod = Budget.toYearMonthValue(dto.year(), dto.month());

        List<Budget> existingActive = budgetRepository.findActiveCandidatesForCategoryAndPeriod(
                userId,
                normalizedCategory,
                dto.month(),
                dto.year(),
                targetPeriod
        );

        if (!existingActive.isEmpty()) {
            throw new ConflictException("Já existe um orçamento ativo para esta categoria neste mês/ano");
        }

        Budget budget = new Budget(
                user,
                normalizedCategory,
                dto.amount(),
                dto.month(),
                dto.year(),
                dto.isRecurring()
        );

        if (budget.isRecurring()) {
            capRecurrenceBeforeFutureBudget(userId, budget, null);
        }

        Budget saved = budgetRepository.save(budget);
        budgetAlertEvaluator.evaluateBudget(saved.getUser(), saved, saved.getMonth(), saved.getYear());
        return BudgetResponseDTO.fromEntity(saved);
    }

    // ==========================================
    // LIST BY PERIOD (Concretos + recorrentes vigentes)
    // ==========================================
    @Transactional(readOnly = true)
    public List<BudgetResponseDTO> listByPeriod(UUID userId, Integer month, Integer year) {
        Period period = resolvePeriod(month, year);

        return resolveEffectiveBudgets(userId, period.month(), period.year())
                .stream()
                .map(budget -> BudgetResponseDTO.fromEffective(budget, period.month(), period.year()))
                .toList();
    }

    // ==========================================
    // GET PROGRESS (Cálculo de metas consumidas)
    // ==========================================
    @Transactional(readOnly = true)
    public List<BudgetProgressDTO> getProgress(UUID userId, Integer month, Integer year) {
        Period period = resolvePeriod(month, year);

        LocalDate startDate = LocalDate.of(period.year(), period.month(), 1);
        LocalDate endDate = startDate.with(TemporalAdjusters.lastDayOfMonth());

        // 1. Busca todos os orçamentos efetivos do usuário para o mês (concretos + recorrentes vigentes)
        List<Budget> budgets = resolveEffectiveBudgets(userId, period.month(), period.year());

        // 2. Busca todas as despesas reais agrupadas por categoria em 1 única query rápida no MySQL
        List<CategoryExpenseDTO> expenses = transactionRepository.sumAmountByCategory(
                userId,
                TransactionType.EXPENSE,
                startDate,
                endDate
        );

        Map<String, BigDecimal> spentMap = expenses.stream()
                .collect(Collectors.toMap(CategoryExpenseDTO::category, CategoryExpenseDTO::total));

        // 3. Monta o DTO de progresso calculando o percentual consumido e se estourou a meta
        return budgets.stream().map(budget -> {
            BigDecimal spent = Transaction.normalizeMonetaryAmount(
                    spentMap.getOrDefault(budget.getCategory(), BigDecimal.ZERO)
            );
            BigDecimal remaining = Transaction.normalizeMonetaryAmount(budget.getAmount().subtract(spent));

            BigDecimal percentageUsed = Transaction.normalizeMonetaryAmount(BigDecimal.ZERO);
            if (budget.getAmount().compareTo(BigDecimal.ZERO) > 0) {
                percentageUsed = spent.multiply(BigDecimal.valueOf(100))
                        .divide(budget.getAmount(), 2, RoundingMode.HALF_EVEN);
            }

            boolean exceeded = spent.compareTo(budget.getAmount()) > 0;
            boolean inherited = budget.isInheritedFor(period.month(), period.year());

            return new BudgetProgressDTO(
                    budget.getId(),
                    budget.getCategory(),
                    budget.getAmount(),
                    spent,
                    remaining,
                    percentageUsed,
                    exceeded,
                    budget.isRecurring(),
                    inherited
            );
        }).toList();
    }

    // ==========================================
    // UPDATE (Atualiza ou divide recorrência preservando meses passados)
    // ==========================================
    public BudgetResponseDTO update(UUID id, UUID userId, BudgetUpdateDTO dto) {
        Budget budget = budgetRepository.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new NotFoundException("Orçamento não encontrado"));

        String targetCategory = (dto.category() != null)
                ? Transaction.normalizeCategory(dto.category())
                : budget.getCategory();
        int targetMonth = (dto.month() != null) ? dto.month() : budget.getMonth();
        int targetYear = (dto.year() != null) ? dto.year() : budget.getYear();
        boolean targetRecurring = (dto.recurring() != null) ? dto.recurring() : budget.isRecurring();

        int startPeriod = budget.startPeriodValue();
        int targetPeriod = Budget.toYearMonthValue(targetYear, targetMonth);

        // Caso A: Edição de um mês subsequente (herdado) de um orçamento recorrente -> divide preservando o passado
        if (budget.isRecurring() && targetPeriod > startPeriod) {
            ensureNoActiveConflict(userId, targetCategory, targetMonth, targetYear, id);

            boolean sameCategory = targetCategory.equals(budget.getCategory());
            Integer previousEndMonth = budget.getRecurrenceEndMonth();
            Integer previousEndYear = budget.getRecurrenceEndYear();
            Integer previousEndPeriod = budget.endPeriodValue();

            if (previousEndPeriod == null || previousEndPeriod >= targetPeriod) {
                YearMonth monthBeforeTarget = YearMonth.of(targetYear, targetMonth).minusMonths(1);
                budget.endRecurrenceAt(monthBeforeTarget.getMonthValue(), monthBeforeTarget.getYear());
                budgetRepository.save(budget);
            }

            Budget splitBudget = new Budget(
                    budget.getUser(),
                    targetCategory,
                    dto.amount(),
                    targetMonth,
                    targetYear,
                    targetRecurring
            );

            if (targetRecurring) {
                if (sameCategory && previousEndPeriod != null && previousEndPeriod >= targetPeriod) {
                    splitBudget.endRecurrenceAt(previousEndMonth, previousEndYear);
                }
                capRecurrenceBeforeFutureBudget(userId, splitBudget, id);
            }

            Budget savedSplit = budgetRepository.save(splitBudget);
            budgetAlertEvaluator.evaluateBudget(savedSplit.getUser(), savedSplit, savedSplit.getMonth(), savedSplit.getYear());
            return BudgetResponseDTO.fromEntity(savedSplit);
        }

        // Caso B: Atualização direta no mês de origem (ou orçamento avulso)
        boolean keyChanged = !targetCategory.equals(budget.getCategory())
                || targetMonth != budget.getMonth()
                || targetYear != budget.getYear();

        if (keyChanged) {
            ensureNoActiveConflict(userId, targetCategory, targetMonth, targetYear, id);
            if (!targetCategory.equals(budget.getCategory())) {
                budget.clearRecurrenceEnd();
            }
        }

        budget.update(targetCategory, dto.amount(), targetMonth, targetYear, targetRecurring);

        if (targetRecurring) {
            capRecurrenceBeforeFutureBudget(userId, budget, id);
        }

        Budget saved = budgetRepository.save(budget);
        budgetAlertEvaluator.evaluateBudget(saved.getUser(), saved, saved.getMonth(), saved.getYear());
        return BudgetResponseDTO.fromEntity(saved);
    }

    // ==========================================
    // DELETE (Hard Delete no mês de origem ou encerra recorrência em meses futuros)
    // ==========================================
    public void delete(UUID id, UUID userId) {
        delete(id, userId, null, null);
    }

    public void delete(UUID id, UUID userId, Integer month, Integer year) {
        if ((month != null) != (year != null)) {
            throw new BusinessException("Informe mês e ano juntos para encerrar a recorrência do orçamento");
        }
        if (month != null) {
            validatePeriodValues(month, year);
        }

        Budget budget = budgetRepository.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new NotFoundException("Orçamento não encontrado"));

        if (budget.isRecurring() && month != null) {
            int targetPeriod = Budget.toYearMonthValue(year, month);
            if (targetPeriod > budget.startPeriodValue()) {
                Integer currentEnd = budget.endPeriodValue();
                if (currentEnd == null || currentEnd >= targetPeriod) {
                    YearMonth monthBeforeTarget = YearMonth.of(year, month).minusMonths(1);
                    budget.endRecurrenceAt(monthBeforeTarget.getMonthValue(), monthBeforeTarget.getYear());
                    budgetRepository.save(budget);
                }
                return;
            }
        }

        budgetRepository.delete(budget);
    }

    // ==========================================
    // HELPERS PRIVADOS
    // ==========================================
    private List<Budget> resolveEffectiveBudgets(UUID userId, int month, int year) {
        int targetPeriod = Budget.toYearMonthValue(year, month);
        List<Budget> candidates = budgetRepository.findActiveCandidatesForPeriod(userId, month, year, targetPeriod);

        Map<String, Budget> effectiveByCategory = new LinkedHashMap<>();
        for (Budget candidate : candidates) {
            Budget current = effectiveByCategory.get(candidate.getCategory());
            if (current == null || candidate.startPeriodValue() > current.startPeriodValue()) {
                effectiveByCategory.put(candidate.getCategory(), candidate);
            }
        }

        return effectiveByCategory.values().stream()
                .sorted(Comparator.comparing(Budget::getCategory))
                .toList();
    }

    private void ensureNoActiveConflict(UUID userId, String category, int month, int year, UUID excludeId) {
        int targetPeriod = Budget.toYearMonthValue(year, month);
        boolean conflict = budgetRepository.findActiveCandidatesForCategoryAndPeriod(
                        userId, category, month, year, targetPeriod)
                .stream()
                .anyMatch(existing -> !existing.getId().equals(excludeId));

        if (conflict) {
            throw new ConflictException("Já existe um orçamento ativo para esta categoria neste mês/ano");
        }
    }

    private void capRecurrenceBeforeFutureBudget(UUID userId, Budget budget, UUID excludeId) {
        List<Budget> futureBudgets = budgetRepository.findFutureBudgetsForCategory(
                userId,
                budget.getCategory(),
                budget.startPeriodValue(),
                excludeId
        );

        if (futureBudgets.isEmpty()) {
            return;
        }

        Budget earliestFuture = futureBudgets.getFirst();
        YearMonth capMonth = YearMonth.of(earliestFuture.getYear(), earliestFuture.getMonth()).minusMonths(1);
        int capPeriod = Budget.toYearMonthValue(capMonth.getYear(), capMonth.getMonthValue());
        Integer currentEndPeriod = budget.endPeriodValue();

        if (currentEndPeriod == null || capPeriod < currentEndPeriod) {
            budget.endRecurrenceAt(capMonth.getMonthValue(), capMonth.getYear());
        }
    }

    private Period resolvePeriod(Integer month, Integer year) {
        LocalDate today = AppTime.today();
        int effectiveMonth = (month != null) ? month : today.getMonthValue();
        int effectiveYear = (year != null) ? year : today.getYear();
        validatePeriodValues(effectiveMonth, effectiveYear);
        return new Period(effectiveMonth, effectiveYear);
    }

    private void validatePeriodValues(int month, int year) {
        if (month < 1 || month > 12) {
            throw new BusinessException("O mês deve ser entre 1 e 12");
        }
        if (year < MIN_YEAR || year > MAX_YEAR) {
            throw new BusinessException("O ano deve estar entre 2000 e 2100");
        }
    }

    private record Period(int month, int year) {
    }
}
