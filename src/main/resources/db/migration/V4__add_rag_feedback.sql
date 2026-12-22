-- V4: 用户反馈表（收集赞/踩与 Bad Case 原因，反哺评估集与参数调优）
CREATE TABLE IF NOT EXISTS rag_feedback (
    id         BIGSERIAL PRIMARY KEY,
    question   TEXT        NOT NULL,
    answer     TEXT,
    rating     VARCHAR(16) NOT NULL,
    reason     TEXT,
    trace_id   VARCHAR(64),
    created_at TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_rag_feedback_rating
    ON rag_feedback (rating, created_at DESC);
