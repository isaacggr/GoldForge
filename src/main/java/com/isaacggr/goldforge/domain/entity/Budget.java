package com.isaacggr.goldforge.domain.entity;

import com.isaacggr.goldforge.domain.AppTime;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "budgets", indexes = {
        @Index(name = "idx_budgets_user_period", columnList = "user_id, month, year"),
        @Index(name = "idx_budgets_user_recurring", columnList = "user_id, recurring, year, month")
}, uniqueConstraints = {
        @UniqueConstraint(name = "uk_budgets_user_cat_period", columnNames = {"user_id", "category", "month", "year"})
})
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Budget {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(nullable = false, length = 30)
    private String category;

    @Column(nullable = false, precision = 15, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false)
    private int month;

    @Column(nullable = false)
    private int year;

    @Column(nullable = false)
    private boolean recurring = false;

    @Column(name = "recurrence_end_month")
    private Integer recurrenceEndMonth;

    @Column(name = "recurrence_end_year")
    private Integer recurrenceEndYear;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    public Budget(User user, String category, BigDecimal amount, int month, int year) {
        this(user, category, amount, month, year, false);
    }

    public Budget(User user, String category, BigDecimal amount, int month, int year, boolean recurring) {
        this.user = user;
        this.category = Transaction.normalizeCategory(category);
        this.amount = Transaction.normalizeMonetaryAmount(amount);
        this.month = month;
        this.year = year;
        this.recurring = recurring;
        this.createdAt = AppTime.now();
        this.updatedAt = AppTime.now();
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

    public static int toYearMonthValue(int year, int month) {
        return year * 12 + month;
    }

    public int startPeriodValue() {
        return toYearMonthValue(this.year, this.month);
    }

    public Integer endPeriodValue() {
        if (this.recurrenceEndYear == null || this.recurrenceEndMonth == null) {
            return null;
        }
        return toYearMonthValue(this.recurrenceEndYear, this.recurrenceEndMonth);
    }

    public boolean isInheritedFor(int targetMonth, int targetYear) {
        return this.month != targetMonth || this.year != targetYear;
    }

    // Regras ricas de domínio
    public void updateAmount(BigDecimal newAmount) {
        this.amount = Transaction.normalizeMonetaryAmount(newAmount);
    }

    public void update(String category, BigDecimal amount, int month, int year) {
        update(category, amount, month, year, this.recurring);
    }

    public void update(String category, BigDecimal amount, int month, int year, boolean recurring) {
        this.category = Transaction.normalizeCategory(category);
        this.amount = Transaction.normalizeMonetaryAmount(amount);
        this.month = month;
        this.year = year;
        this.recurring = recurring;
        if (!recurring) {
            clearRecurrenceEnd();
        }
    }

    public void endRecurrenceAt(int endMonth, int endYear) {
        this.recurrenceEndMonth = endMonth;
        this.recurrenceEndYear = endYear;
    }

    public void clearRecurrenceEnd() {
        this.recurrenceEndMonth = null;
        this.recurrenceEndYear = null;
    }
}
