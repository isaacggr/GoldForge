package com.isaacggr.goldforge.domain.entity;

import com.isaacggr.goldforge.domain.AppTime;
import com.isaacggr.goldforge.domain.enums.GoalStatus;
import com.isaacggr.goldforge.exception.ConflictException;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "goals", indexes = {
        @Index(name = "idx_goals_user_primary", columnList = "user_id, is_primary")
})
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Goal {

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

    @Column(name = "target_amount", nullable = false, precision = 15, scale = 2)
    private BigDecimal targetAmount;

    @Column(name = "current_amount", nullable = false, precision = 15, scale = 2)
    private BigDecimal currentAmount = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_EVEN);

    @Column
    private LocalDate deadline;

    @Column(name = "is_primary", nullable = false)
    private boolean primary = false;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private GoalStatus status = GoalStatus.IN_PROGRESS;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt = AppTime.now();

    @Column(name = "updated_at")
    private LocalDateTime updatedAt = AppTime.now();

    public Goal(
            User user,
            String title,
            String description,
            BigDecimal targetAmount,
            LocalDate deadline,
            boolean primary
    ) {
        this.user = user;
        this.title = normalizeRequiredTitle(title);
        this.description = normalizeOptionalText(description);
        this.targetAmount = normalizePositiveAmount(targetAmount, "O valor alvo da meta deve ser maior que zero");
        this.currentAmount = Transaction.normalizeMonetaryAmount(BigDecimal.ZERO);
        this.deadline = deadline;
        this.primary = primary;
        LocalDateTime now = AppTime.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = AppTime.now();
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        this.updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = AppTime.now();
    }

    public void update(
            String title,
            String description,
            BigDecimal targetAmount,
            LocalDate deadline,
            boolean primary
    ) {
        this.title = normalizeRequiredTitle(title);
        this.description = normalizeOptionalText(description);
        BigDecimal previousTarget = this.targetAmount;
        this.targetAmount = normalizePositiveAmount(targetAmount, "O valor alvo da meta deve ser maior que zero");
        this.deadline = deadline;
        this.primary = primary;

        if (this.status == GoalStatus.REALIZED) {
            if (previousTarget != null && this.targetAmount.compareTo(previousTarget) > 0
                    && this.currentAmount.compareTo(this.targetAmount) < 0) {
                this.status = GoalStatus.IN_PROGRESS;
            }
        } else {
            this.status = this.currentAmount.compareTo(this.targetAmount) >= 0
                    ? GoalStatus.COMPLETED
                    : GoalStatus.IN_PROGRESS;
        }
    }

    public void markAsPrimary() {
        this.primary = true;
    }

    public void unmarkAsPrimary() {
        this.primary = false;
    }

    public void applyContribution(BigDecimal amount) {
        BigDecimal normalized = normalizePositiveAmount(amount, "O valor do aporte deve ser maior que zero");
        this.currentAmount = Transaction.normalizeMonetaryAmount(this.currentAmount.add(normalized));
        if (this.status != GoalStatus.REALIZED) {
            this.status = this.currentAmount.compareTo(this.targetAmount) >= 0
                    ? GoalStatus.COMPLETED
                    : GoalStatus.IN_PROGRESS;
        }
    }

    public void revertContribution(BigDecimal amount) {
        BigDecimal normalized = normalizePositiveAmount(amount, "O valor do aporte deve ser maior que zero");
        if (this.currentAmount.compareTo(normalized) < 0) {
            throw new ConflictException(
                    "Não é possível estornar ou reduzir este aporte porque parte do valor já foi sacada da meta. Estorne o saque primeiro."
            );
        }
        this.currentAmount = Transaction.normalizeMonetaryAmount(this.currentAmount.subtract(normalized));
        if (this.status != GoalStatus.REALIZED) {
            this.status = this.currentAmount.compareTo(this.targetAmount) >= 0
                    ? GoalStatus.COMPLETED
                    : GoalStatus.IN_PROGRESS;
        }
    }

    public void revertWithdrawal(BigDecimal amount) {
        BigDecimal normalized = normalizePositiveAmount(amount, "O valor do saque deve ser maior que zero");
        this.currentAmount = Transaction.normalizeMonetaryAmount(this.currentAmount.add(normalized));
        this.status = this.currentAmount.compareTo(this.targetAmount) >= 0
                ? GoalStatus.COMPLETED
                : GoalStatus.IN_PROGRESS;
        this.updatedAt = AppTime.now();
    }

    public void applyWithdrawal(BigDecimal amount) {
        BigDecimal normalized = normalizePositiveAmount(amount, "O valor do saque deve ser maior que zero");
        if (this.currentAmount.compareTo(normalized) < 0) {
            throw new IllegalArgumentException("Saldo insuficiente na meta para realizar o saque");
        }
        this.currentAmount = Transaction.normalizeMonetaryAmount(this.currentAmount.subtract(normalized));
        if (this.status != GoalStatus.REALIZED) {
            this.status = this.currentAmount.compareTo(this.targetAmount) >= 0
                    ? GoalStatus.COMPLETED
                    : GoalStatus.IN_PROGRESS;
        }
    }

    public void markAsRealized() {
        this.status = GoalStatus.REALIZED;
        this.updatedAt = AppTime.now();
    }

    public BigDecimal getRemainingAmount() {
        BigDecimal remaining = this.targetAmount.subtract(this.currentAmount);
        return remaining.compareTo(BigDecimal.ZERO) > 0
                ? Transaction.normalizeMonetaryAmount(remaining)
                : Transaction.normalizeMonetaryAmount(BigDecimal.ZERO);
    }

    /**
     * Calcula o percentual concluído em escala 2 com arredondamento bancário (HALF_EVEN).
     */
    public BigDecimal getPercentage() {
        if (this.targetAmount == null || this.targetAmount.compareTo(BigDecimal.ZERO) <= 0) {
            return Transaction.normalizeMonetaryAmount(BigDecimal.ZERO);
        }
        return this.currentAmount
                .multiply(BigDecimal.valueOf(100))
                .divide(this.targetAmount, 2, RoundingMode.HALF_EVEN);
    }

    public GoalStatus getStatus() {
        if (this.status == GoalStatus.REALIZED) {
            return GoalStatus.REALIZED;
        }
        return this.currentAmount.compareTo(this.targetAmount) >= 0
                ? GoalStatus.COMPLETED
                : GoalStatus.IN_PROGRESS;
    }

    public boolean isCompleted() {
        GoalStatus currentStatus = getStatus();
        return currentStatus == GoalStatus.COMPLETED || currentStatus == GoalStatus.REALIZED;
    }

    private static String normalizeRequiredTitle(String title) {
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("O título da meta é obrigatório");
        }
        return title.trim();
    }

    private static BigDecimal normalizePositiveAmount(BigDecimal amount, String message) {
        BigDecimal normalized = Transaction.normalizeMonetaryAmount(amount);
        if (normalized == null || normalized.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException(message);
        }
        return normalized;
    }

    public static String normalizeOptionalText(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        return text.trim();
    }
}
