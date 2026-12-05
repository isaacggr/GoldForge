-- ==============================================================================
-- V17: Suporte a orçamentos recorrentes ("Repetir todos os meses")
-- ==============================================================================

ALTER TABLE budgets
    ADD COLUMN recurring BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN recurrence_end_month INT NULL,
    ADD COLUMN recurrence_end_year INT NULL;

CREATE INDEX idx_budgets_user_recurring ON budgets (user_id, recurring, year, month);
