-- ==============================================================================
-- V16: Hardening de concorrência (@Version) e dia âncora de recorrência em bills
-- ==============================================================================

ALTER TABLE bills
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN recurrence_day INT NULL;

UPDATE bills
SET recurrence_day = DAY(due_date)
WHERE recurrence <> 'ONCE' AND recurrence_day IS NULL;

ALTER TABLE goals
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

ALTER TABLE user_game_profiles
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

ALTER TABLE user_quests
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
