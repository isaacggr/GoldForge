package com.isaacggr.goldforge.service;

import com.isaacggr.goldforge.domain.entity.Bill;
import com.isaacggr.goldforge.domain.entity.Transaction;
import com.isaacggr.goldforge.domain.enums.TimeSeriesGranularity;
import com.isaacggr.goldforge.domain.enums.TransactionType;
import com.isaacggr.goldforge.dto.dashboard.CategoryExpenseDTO;
import com.isaacggr.goldforge.dto.dashboard.DashboardSummaryDTO;
import com.isaacggr.goldforge.dto.dashboard.DashboardTimeseriesDTO;
import com.isaacggr.goldforge.exception.BusinessException;
import com.isaacggr.goldforge.exception.ConflictException;
import com.isaacggr.goldforge.repository.TransactionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class DashboardService {

    private static final int AUTO_DAILY_MAX_DAYS = 45;
    private static final int MAX_DAILY_RANGE_DAYS = 366;
    private static final int MAX_MONTHLY_RANGE_MONTHS = 60;
    private static final int DEFAULT_MONTHLY_LOOKBACK_MONTHS = 6;

    private final TransactionRepository transactionRepository;

    public DashboardService(TransactionRepository transactionRepository) {
        this.transactionRepository = transactionRepository;
    }

    public DashboardSummaryDTO getSummary(UUID userId, LocalDate startDate, LocalDate endDate) {
        LocalDate today = LocalDate.now(Bill.DEFAULT_ZONE);

        // Se as datas não forem informadas, assume o mês corrente (do primeiro ao último dia em America/Sao_Paulo)
        LocalDate effectiveStartDate = (startDate != null)
                ? startDate
                : today.withDayOfMonth(1);

        LocalDate effectiveEndDate = (endDate != null)
                ? endDate
                : today.with(TemporalAdjusters.lastDayOfMonth());

        if (effectiveStartDate.isAfter(effectiveEndDate)) {
            throw new ConflictException("A data inicial não pode ser posterior à data final");
        }

        // Agregação agrupada por tipo (1 query por período em vez de 3 queries separadas)
        Map<TransactionType, BigDecimal> currentTotals = aggregateTotalsByType(userId, effectiveStartDate, effectiveEndDate);
        BigDecimal totalIncome = currentTotals.get(TransactionType.INCOME);
        BigDecimal totalExpense = currentTotals.get(TransactionType.EXPENSE);
        BigDecimal totalSavings = currentTotals.get(TransactionType.SAVINGS);

        BigDecimal balance = normalizeScale(totalIncome.subtract(totalExpense).subtract(totalSavings));

        List<CategoryExpenseDTO> expensesByCategory = transactionRepository
                .sumAmountByCategory(userId, TransactionType.EXPENSE, effectiveStartDate, effectiveEndDate);

        LocalDate[] previousRange = resolvePreviousPeriod(effectiveStartDate, effectiveEndDate);
        LocalDate prevStart = previousRange[0];
        LocalDate prevEnd = previousRange[1];

        Map<TransactionType, BigDecimal> previousTotals = aggregateTotalsByType(userId, prevStart, prevEnd);
        BigDecimal previousIncome = previousTotals.get(TransactionType.INCOME);
        BigDecimal previousExpense = previousTotals.get(TransactionType.EXPENSE);
        BigDecimal previousSavings = previousTotals.get(TransactionType.SAVINGS);

        BigDecimal previousBalance = normalizeScale(previousIncome.subtract(previousExpense).subtract(previousSavings));

        DashboardSummaryDTO.PreviousPeriod previous = new DashboardSummaryDTO.PreviousPeriod(
                prevStart,
                prevEnd,
                previousIncome,
                previousExpense,
                previousSavings,
                previousBalance
        );

        DashboardSummaryDTO.Variation variation = new DashboardSummaryDTO.Variation(
                calculatePercentageVariation(totalIncome, previousIncome),
                calculatePercentageVariation(totalExpense, previousExpense),
                calculatePercentageVariation(balance, previousBalance),
                normalizeScale(totalIncome.subtract(previousIncome)),
                normalizeScale(totalExpense.subtract(previousExpense)),
                normalizeScale(balance.subtract(previousBalance))
        );

        return new DashboardSummaryDTO(
                effectiveStartDate,
                effectiveEndDate,
                totalIncome,
                totalExpense,
                totalSavings,
                balance,
                expensesByCategory,
                previous,
                variation
        );
    }

    private Map<TransactionType, BigDecimal> aggregateTotalsByType(UUID userId, LocalDate startDate, LocalDate endDate) {
        Map<TransactionType, BigDecimal> totals = new HashMap<>();
        BigDecimal zero = normalizeScale(BigDecimal.ZERO);
        totals.put(TransactionType.INCOME, zero);
        totals.put(TransactionType.EXPENSE, zero);
        totals.put(TransactionType.SAVINGS, zero);

        List<TransactionRepository.TypeAggregate> rows = transactionRepository
                .sumAmountGroupedByTypeAndPeriod(userId, startDate, endDate);
        if (rows != null) {
            for (TransactionRepository.TypeAggregate row : rows) {
                if (row.type() != null) {
                    totals.put(row.type(), coalesceZero(row.total()));
                }
            }
        }
        return totals;
    }

    public DashboardTimeseriesDTO getTimeseries(
            UUID userId,
            LocalDate startDate,
            LocalDate endDate,
            TimeSeriesGranularity granularity
    ) {
        LocalDate today = LocalDate.now(Bill.DEFAULT_ZONE);
        LocalDate effectiveStartDate;
        LocalDate effectiveEndDate;

        if (startDate == null && endDate == null && granularity == TimeSeriesGranularity.MONTHLY) {
            YearMonth currentMonth = YearMonth.from(today);
            effectiveStartDate = currentMonth.minusMonths(DEFAULT_MONTHLY_LOOKBACK_MONTHS - 1).atDay(1);
            effectiveEndDate = currentMonth.atEndOfMonth();
        } else {
            effectiveStartDate = (startDate != null) ? startDate : today.withDayOfMonth(1);
            effectiveEndDate = (endDate != null) ? endDate : today.with(TemporalAdjusters.lastDayOfMonth());
        }

        if (effectiveStartDate.isAfter(effectiveEndDate)) {
            throw new ConflictException("A data inicial não pode ser posterior à data final");
        }

        long spanDays = ChronoUnit.DAYS.between(effectiveStartDate, effectiveEndDate) + 1;
        TimeSeriesGranularity effectiveGranularity = (granularity != null)
                ? granularity
                : (spanDays <= AUTO_DAILY_MAX_DAYS ? TimeSeriesGranularity.DAILY : TimeSeriesGranularity.MONTHLY);

        validateRangeLimit(effectiveStartDate, effectiveEndDate, effectiveGranularity, spanDays);

        List<TransactionRepository.DailyAggregate> rows = transactionRepository.aggregateByDateAndType(
                userId, effectiveStartDate, effectiveEndDate
        );

        List<DashboardTimeseriesDTO.Point> points = (effectiveGranularity == TimeSeriesGranularity.DAILY)
                ? buildDailyPoints(effectiveStartDate, effectiveEndDate, rows)
                : buildMonthlyPoints(effectiveStartDate, effectiveEndDate, rows);

        return new DashboardTimeseriesDTO(effectiveStartDate, effectiveEndDate, effectiveGranularity, points);
    }

    private void validateRangeLimit(
            LocalDate startDate,
            LocalDate endDate,
            TimeSeriesGranularity granularity,
            long spanDays
    ) {
        if (granularity == TimeSeriesGranularity.DAILY && spanDays > MAX_DAILY_RANGE_DAYS) {
            throw new BusinessException(
                    "Para granularidade diária, o período máximo é de " + MAX_DAILY_RANGE_DAYS
                            + " dias. Utilize granularity=MONTHLY para intervalos maiores."
            );
        }

        if (granularity == TimeSeriesGranularity.MONTHLY) {
            long monthSpan = ChronoUnit.MONTHS.between(YearMonth.from(startDate), YearMonth.from(endDate)) + 1;
            if (monthSpan > MAX_MONTHLY_RANGE_MONTHS) {
                throw new BusinessException(
                        "Para granularidade mensal, o período máximo é de " + MAX_MONTHLY_RANGE_MONTHS + " meses."
                );
            }
        }
    }

    private List<DashboardTimeseriesDTO.Point> buildDailyPoints(
            LocalDate startDate,
            LocalDate endDate,
            List<TransactionRepository.DailyAggregate> rows
    ) {
        Map<LocalDate, BigDecimal> incomeMap = new HashMap<>();
        Map<LocalDate, BigDecimal> expenseMap = new HashMap<>();
        Map<LocalDate, BigDecimal> savingsMap = new HashMap<>();

        if (rows != null) {
            for (TransactionRepository.DailyAggregate row : rows) {
                if (row.type() == TransactionType.INCOME) {
                    incomeMap.merge(row.date(), coalesceZero(row.total()), BigDecimal::add);
                } else if (row.type() == TransactionType.EXPENSE) {
                    expenseMap.merge(row.date(), coalesceZero(row.total()), BigDecimal::add);
                } else if (row.type() == TransactionType.SAVINGS) {
                    savingsMap.merge(row.date(), coalesceZero(row.total()), BigDecimal::add);
                }
            }
        }

        List<DashboardTimeseriesDTO.Point> points = new ArrayList<>();
        BigDecimal cumulative = normalizeScale(BigDecimal.ZERO);

        for (LocalDate cursor = startDate; !cursor.isAfter(endDate); cursor = cursor.plusDays(1)) {
            BigDecimal income = normalizeScale(incomeMap.getOrDefault(cursor, BigDecimal.ZERO));
            BigDecimal expense = normalizeScale(expenseMap.getOrDefault(cursor, BigDecimal.ZERO));
            BigDecimal savings = normalizeScale(savingsMap.getOrDefault(cursor, BigDecimal.ZERO));
            BigDecimal balance = normalizeScale(income.subtract(expense).subtract(savings));
            cumulative = normalizeScale(cumulative.add(balance));

            points.add(new DashboardTimeseriesDTO.Point(
                    cursor.toString(),
                    cursor,
                    income,
                    expense,
                    savings,
                    balance,
                    cumulative
            ));
        }

        return points;
    }

    private List<DashboardTimeseriesDTO.Point> buildMonthlyPoints(
            LocalDate startDate,
            LocalDate endDate,
            List<TransactionRepository.DailyAggregate> rows
    ) {
        Map<YearMonth, BigDecimal> incomeMap = new HashMap<>();
        Map<YearMonth, BigDecimal> expenseMap = new HashMap<>();
        Map<YearMonth, BigDecimal> savingsMap = new HashMap<>();

        if (rows != null) {
            for (TransactionRepository.DailyAggregate row : rows) {
                YearMonth ym = YearMonth.from(row.date());
                if (row.type() == TransactionType.INCOME) {
                    incomeMap.merge(ym, coalesceZero(row.total()), BigDecimal::add);
                } else if (row.type() == TransactionType.EXPENSE) {
                    expenseMap.merge(ym, coalesceZero(row.total()), BigDecimal::add);
                } else if (row.type() == TransactionType.SAVINGS) {
                    savingsMap.merge(ym, coalesceZero(row.total()), BigDecimal::add);
                }
            }
        }

        List<DashboardTimeseriesDTO.Point> points = new ArrayList<>();
        BigDecimal cumulative = normalizeScale(BigDecimal.ZERO);

        YearMonth startYm = YearMonth.from(startDate);
        YearMonth endYm = YearMonth.from(endDate);

        for (YearMonth cursor = startYm; !cursor.isAfter(endYm); cursor = cursor.plusMonths(1)) {
            BigDecimal income = normalizeScale(incomeMap.getOrDefault(cursor, BigDecimal.ZERO));
            BigDecimal expense = normalizeScale(expenseMap.getOrDefault(cursor, BigDecimal.ZERO));
            BigDecimal savings = normalizeScale(savingsMap.getOrDefault(cursor, BigDecimal.ZERO));
            BigDecimal balance = normalizeScale(income.subtract(expense).subtract(savings));
            cumulative = normalizeScale(cumulative.add(balance));

            points.add(new DashboardTimeseriesDTO.Point(
                    cursor.toString(),
                    cursor.atDay(1),
                    income,
                    expense,
                    savings,
                    balance,
                    cumulative
            ));
        }

        return points;
    }

    private LocalDate[] resolvePreviousPeriod(LocalDate startDate, LocalDate endDate) {
        YearMonth startYm = YearMonth.from(startDate);
        YearMonth endYm = YearMonth.from(endDate);

        // Compara meses calendários completos entre si (evita truncar dias em meses de 28/30/31 dias)
        boolean isFullMonthAligned = startDate.getDayOfMonth() == 1
                && endDate.equals(endYm.atEndOfMonth())
                && !endYm.isBefore(startYm);

        if (isFullMonthAligned) {
            long monthSpan = ChronoUnit.MONTHS.between(startYm, endYm) + 1;
            YearMonth prevStartYm = startYm.minusMonths(monthSpan);
            YearMonth prevEndYm = startYm.minusMonths(1);
            return new LocalDate[]{prevStartYm.atDay(1), prevEndYm.atEndOfMonth()};
        }

        long daySpan = ChronoUnit.DAYS.between(startDate, endDate) + 1;
        LocalDate prevEnd = startDate.minusDays(1);
        LocalDate prevStart = prevEnd.minusDays(daySpan - 1);
        return new LocalDate[]{prevStart, prevEnd};
    }

    private BigDecimal calculatePercentageVariation(BigDecimal current, BigDecimal previous) {
        if (previous.compareTo(BigDecimal.ZERO) == 0) {
            return (current.compareTo(BigDecimal.ZERO) == 0)
                    ? normalizeScale(BigDecimal.ZERO)
                    : null;
        }
        return current.subtract(previous)
                .multiply(BigDecimal.valueOf(100))
                .divide(previous.abs(), 2, RoundingMode.HALF_EVEN);
    }

    private BigDecimal coalesceZero(BigDecimal value) {
        return (value != null)
                ? normalizeScale(value)
                : normalizeScale(BigDecimal.ZERO);
    }

    private BigDecimal normalizeScale(BigDecimal value) {
        return Transaction.normalizeMonetaryAmount(value);
    }
}
