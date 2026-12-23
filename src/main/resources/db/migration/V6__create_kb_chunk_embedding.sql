-- V6: LangChain4j RAG 向量表（pgvector）
-- 表结构与 LangChain4j PgVectorEmbeddingStore 1.0.0-beta3 对齐：
--   embedding_id UUID PRIMARY KEY
--   embedding    vector(1024)          -- 与 OpenAiEmbeddingModel 输出维度一致
--   text         TEXT                  -- 切片原始文本
--   metadata     JSONB                 -- 需配合 MetadataStorageMode.COMBINED_JSONB
-- 说明：metadata 中约定保存 chunkId、documentId、versionId、title、section、version、tenantId 等业务字段。

CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE IF NOT EXISTS kb_chunk_embedding (
    embedding_id  UUID PRIMARY KEY,
    embedding     vector(1024) NOT NULL,
    text          TEXT NULL,
    metadata      JSONB NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

COMMENT ON TABLE  kb_chunk_embedding             IS 'RAG 切片向量表（pgvector），与 LangChain4j PgVectorEmbeddingStore 对齐';
COMMENT ON COLUMN kb_chunk_embedding.embedding_id IS '向量主键 UUID，由 LangChain4j 生成或业务指定';
COMMENT ON COLUMN kb_chunk_embedding.embedding    IS '1024 维向量，距离度量 COSINE';
COMMENT ON COLUMN kb_chunk_embedding.text         IS '切片原始文本，用于检索后拼 Prompt 与展示来源';
COMMENT ON COLUMN kb_chunk_embedding.metadata     IS 'JSONB 元数据：chunkId/documentId/versionId/title/section/version/tenantId 等';
COMMENT ON COLUMN kb_chunk_embedding.created_at   IS '创建时间';

-- HNSW 向量索引（余弦距离）；比 IVFFlat 查询更稳，数据量增大后可调 m / ef_construction
CREATE INDEX IF NOT EXISTS idx_kb_chunk_embedding_hnsw
    ON kb_chunk_embedding USING hnsw (embedding vector_cosine_ops)
    WITH (m = 16, ef_construction = 64);

-- JSONB 通用过滤索引
CREATE INDEX IF NOT EXISTS idx_kb_chunk_embedding_metadata_gin
    ON kb_chunk_embedding USING gin (metadata jsonb_path_ops);

-- 常用业务过滤字段（与 metadata 中的 key 对应）
CREATE INDEX IF NOT EXISTS idx_kb_chunk_embedding_tenant
    ON kb_chunk_embedding ((metadata ->> 'tenantId'));

CREATE INDEX IF NOT EXISTS idx_kb_chunk_embedding_title
    ON kb_chunk_embedding ((metadata ->> 'title'));

CREATE INDEX IF NOT EXISTS idx_kb_chunk_embedding_version
    ON kb_chunk_embedding ((metadata ->> 'version'));
