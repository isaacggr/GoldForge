-- ==============================================================================
-- V18: Hardening operacional e de segurança
-- - token_version em users para revogação imediata de JWT sem Redis
-- - índice (user_id, period_key) em user_quests para acelerar GET /quests
-- - tabela leve cron_email_dispatches para deduplicação de e-mails de crons
-- ==============================================================================

ALTER TABLE users
    ADD COLUMN token_version INT NOT NULL DEFAULT 0;

CREATE INDEX idx_user_quests_user_period ON user_quests (user_id, period_key);

CREATE TABLE cron_email_dispatches (
    dedup_key VARCHAR(120) NOT NULL PRIMARY KEY,
    sent_at DATETIME NOT NULL
);
