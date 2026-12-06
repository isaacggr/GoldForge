package com.isaacggr.goldforge.domain.entity;

import com.isaacggr.goldforge.domain.AppTime;
import com.isaacggr.goldforge.domain.enums.BillRecurrence;
import com.isaacggr.goldforge.domain.enums.BillStatus;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

@Entity
@Table(name = "bills", indexes = {
        @Index(name = "idx_bills_user_status_due", columnList = "user_id, status, due_date"),
        @Index(name = "idx_bills_status_due", columnList = "status, due_date")
})
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Bill {

    public static final ZoneId DEFAULT_ZONE = AppTime.SAO_PAULO;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(nullable = false, updatable = false)
    private UUID id;

    @Version
    @Column(nullable = false)
    private Long version = 0L;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(nullable = false, length = 80)
    private String title;

    @Column(length = 255)
    private String description;

    @Column(nullable = false, length = 30)
    private String category;

    @Column(nullable = false, precision = 15, scale = 2)
    private BigDecimal amount;

    @Column(name = "due_date", nullable = false)
    private LocalDate dueDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private BillRecurrence recurrence = BillRecurrence.ONCE;

    /**
     * Dia âncora do vencimento recorrente (1..31), preservando contas do dia 31 após meses curtos (ex.: fevereiro).
     */
    @Column(name = "recurrence_day")
    private Integer recurrenceDay;

    // Persistido apenas como PENDING ou PAID; OVERDUE é derivado em tempo real comparando dueDate com hoje.
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private BillStatus status = BillStatus.PENDING;

    @Column(name = "paid_at")
    private LocalDate paidAt;

    @Column(name = "paid_transaction_id")
    private UUID paidTransactionId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "installment_group_id")
    private InstallmentGroup installmentGroup;

    @Column(name = "installment_number")
    private Integer installmentNumber;

    @Column(name = "total_installments")
    private Integer totalInstallments;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt = AppTime.now();

    @Column(name = "updated_at")
    private LocalDateTime updatedAt = AppTime.now();

    public Bill(
            User user,
            String title,
            String description,
            String category,
            BigDecimal amount,
            LocalDate dueDate,
            BillRecurrence recurrence
    ) {
        this.user = user;
        this.title = normalizeRequiredTitle(title);
        this.description = Goal.normalizeOptionalText(description);
        this.category = Transaction.normalizeCategory(category);
        this.amount = normalizePositiveAmount(amount);
        this.dueDate = requireDueDate(dueDate);
        this.recurrence = (recurrence != null) ? recurrence : BillRecurrence.ONCE;
        this.recurrenceDay = (this.recurrence != BillRecurrence.ONCE) ? this.dueDate.getDayOfMonth() : null;
        this.status = BillStatus.PENDING;
        this.createdAt = AppTime.now();
        this.updatedAt = AppTime.now();
    }

    public Bill(
            User user,
            String title,
            String description,
            String category,
            BigDecimal amount,
            LocalDate dueDate,
            BillRecurrence recurrence,
            InstallmentGroup installmentGroup,
            Integer installmentNumber,
            Integer totalInstallments
    ) {
        this(user, title, description, category, amount, dueDate, recurrence);
        this.installmentGroup = installmentGroup;
        this.installmentNumber = installmentNumber;
        this.totalInstallments = totalInstallments;
    }

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = AppTime.now();
        }
        this.updatedAt = AppTime.now();
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = AppTime.now();
    }

    public void update(
            String title,
            String description,
            String category,
            BigDecimal amount,
            LocalDate dueDate,
            BillRecurrence recurrence
    ) {
        this.title = normalizeRequiredTitle(title);
        this.description = Goal.normalizeOptionalText(description);
        this.category = Transaction.normalizeCategory(category);
        this.amount = normalizePositiveAmount(amount);
        this.dueDate = requireDueDate(dueDate);
        this.recurrence = (recurrence != null) ? recurrence : BillRecurrence.ONCE;
        this.recurrenceDay = (this.recurrence != BillRecurrence.ONCE) ? this.dueDate.getDayOfMonth() : null;
    }

    public void markAsPaid(LocalDate paidDate, UUID paidTransactionId) {
        this.status = BillStatus.PAID;
        this.paidAt = (paidDate != null) ? paidDate : com.isaacggr.goldforge.domain.AppTime.today();
        this.paidTransactionId = paidTransactionId;
    }

    public void reopenAsPending() {
        this.status = BillStatus.PENDING;
        this.paidAt = null;
        this.paidTransactionId = null;
        this.updatedAt = com.isaacggr.goldforge.domain.AppTime.now();
    }

    public boolean isPaid() {
        return this.status == BillStatus.PAID;
    }

    public BillStatus getStatus() {
        return getStatusOn(LocalDate.now(DEFAULT_ZONE));
    }

    /**
     * Deriva OVERDUE dinamicamente para contas pendentes já vencidas sem depender de job noturno no banco.
     */
    public BillStatus getStatusOn(LocalDate referenceDate) {
        LocalDate today = (referenceDate != null) ? referenceDate : LocalDate.now(DEFAULT_ZONE);
        if (this.status == BillStatus.PENDING && this.dueDate != null && this.dueDate.isBefore(today)) {
            return BillStatus.OVERDUE;
        }
        return this.status;
    }

    public long getDueInDays() {
        return getDueInDaysOn(LocalDate.now(DEFAULT_ZONE));
    }

    public long getDueInDaysOn(LocalDate referenceDate) {
        LocalDate today = (referenceDate != null) ? referenceDate : LocalDate.now(DEFAULT_ZONE);
        return ChronoUnit.DAYS.between(today, this.dueDate);
    }

    public Optional<LocalDate> nextDueDate() {
        int anchorDay = resolveAnchorDay();
        return switch (this.recurrence) {
            case MONTHLY -> {
                YearMonth nextMonth = YearMonth.from(this.dueDate).plusMonths(1);
                yield Optional.of(nextMonth.atDay(Math.min(anchorDay, nextMonth.lengthOfMonth())));
            }
            case YEARLY -> {
                YearMonth nextYearMonth = YearMonth.from(this.dueDate).plusYears(1);
                yield Optional.of(nextYearMonth.atDay(Math.min(anchorDay, nextYearMonth.lengthOfMonth())));
            }
            case ONCE -> Optional.empty();
        };
    }

    public Optional<Bill> createNextRecurringBill() {
        int anchorDay = resolveAnchorDay();
        return nextDueDate().map(nextDate -> {
            Bill next = new Bill(
                    this.user,
                    this.title,
                    this.description,
                    this.category,
                    this.amount,
                    nextDate,
                    this.recurrence
            );
            next.recurrenceDay = anchorDay;
            return next;
        });
    }

    private int resolveAnchorDay() {
        if (this.recurrenceDay != null && this.recurrenceDay >= 1 && this.recurrenceDay <= 31) {
            return this.recurrenceDay;
        }
        return this.dueDate.getDayOfMonth();
    }

    private static String normalizeRequiredTitle(String title) {
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("O título da conta é obrigatório");
        }
        return title.trim();
    }

    private static BigDecimal normalizePositiveAmount(BigDecimal amount) {
        BigDecimal normalized = Transaction.normalizeMonetaryAmount(amount);
        if (normalized == null || normalized.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("O valor da conta deve ser maior que zero");
        }
        return normalized;
    }

    private static LocalDate requireDueDate(LocalDate dueDate) {
        if (dueDate == null) {
            throw new IllegalArgumentException("A data de vencimento é obrigatória");
        }
        return dueDate;
    }
}
