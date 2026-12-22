-- V1: 初始化 RAG 知识库事实源表（PostgreSQL）

-- 1. 知识库文档主表
CREATE TABLE IF NOT EXISTS kb_document (
    id                 BIGSERIAL PRIMARY KEY,
    tenant_id          VARCHAR(64)  NOT NULL DEFAULT 'default',
    kb_id              VARCHAR(64)  NOT NULL DEFAULT 'default',
    title              VARCHAR(255) NOT NULL,
    filename           VARCHAR(255),
    status             VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    current_version_id BIGINT,
    created_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_kb_document_tenant_kb_title
    ON kb_document (tenant_id, kb_id, title);

-- 2. 文档版本表（记录每次内容变更与状态机）
CREATE TABLE IF NOT EXISTS kb_document_version (
    id              BIGSERIAL PRIMARY KEY,
    document_id     BIGINT       NOT NULL,
    version_no      INT          NOT NULL,
    content_hash    VARCHAR(64)  NOT NULL,
    content_type    VARCHAR(32)  NOT NULL DEFAULT 'markdown',
    status          VARCHAR(32)  NOT NULL DEFAULT 'PENDING',
    chunk_count     INT          NOT NULL DEFAULT 0,
    error_message   TEXT,
    created_at      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ready_at        TIMESTAMP,
    CONSTRAINT uk_kb_doc_version UNIQUE (document_id, version_no)
);

CREATE INDEX IF NOT EXISTS idx_kb_doc_version_hash
    ON kb_document_version (content_hash);

-- 3. 文档切片表（与 Milvus 向量对应）
CREATE TABLE IF NOT EXISTS kb_chunk (
    id            VARCHAR(64) PRIMARY KEY,
    version_id    BIGINT      NOT NULL,
    chunk_index   INT         NOT NULL,
    section       VARCHAR(255),
    content_hash  VARCHAR(64) NOT NULL,
    text          TEXT        NOT NULL,
    token_count   INT         NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_kb_chunk_version
    ON kb_chunk (version_id);

-- 4. 异步入库任务表（支持幂等与失败重试）
CREATE TABLE IF NOT EXISTS ingestion_job (
    id              BIGSERIAL PRIMARY KEY,
    tenant_id       VARCHAR(64)  NOT NULL DEFAULT 'default',
    kb_id           VARCHAR(64)  NOT NULL DEFAULT 'default',
    document_id     BIGINT,
    version_id      BIGINT,
    status          VARCHAR(32)  NOT NULL DEFAULT 'PENDING',
    retry_count     INT          NOT NULL DEFAULT 0,
    idempotency_key VARCHAR(128) NOT NULL,
    error_message   TEXT,
    created_at      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_ingestion_idempotency UNIQUE (idempotency_key)
);
