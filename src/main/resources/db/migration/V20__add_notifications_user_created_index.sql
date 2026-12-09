-- Índice para acelerar GET /notifications (listagem ordenada por data de criação sem filtro is_read)
CREATE INDEX idx_notifications_user_created
    ON notifications (user_id, created_at);
