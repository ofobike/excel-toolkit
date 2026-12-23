-- V7: 将多版本关联字段显式化到向量表
-- 说明：LangChain4j PgVectorEmbeddingStore 默认只写 embedding_id / embedding / text / metadata，
-- 以下新增列均可为空，不阻塞其插入；业务层可在 add 返回 embedding_id 后回填，或把版本信息写入 metadata。

ALTER TABLE kb_chunk_embedding
    ADD COLUMN IF NOT EXISTS document_id BIGINT,
    ADD COLUMN IF NOT EXISTS version_id BIGINT,
    ADD COLUMN IF NOT EXISTS doc_version_tag VARCHAR(64),
    ADD COLUMN IF NOT EXISTS chunk_id VARCHAR(64),
    ADD COLUMN IF NOT EXISTS embedding_model VARCHAR(64),
    ADD COLUMN IF NOT EXISTS dimension INT;

COMMENT ON COLUMN kb_chunk_embedding.document_id IS '关联 kb_document.id';
COMMENT ON COLUMN kb_chunk_embedding.version_id IS '关联 kb_document_version.id';
COMMENT ON COLUMN kb_chunk_embedding.doc_version_tag IS '业务版本号，如 v1/v2';
COMMENT ON COLUMN kb_chunk_embedding.chunk_id IS '关联 kb_chunk.id';
COMMENT ON COLUMN kb_chunk_embedding.embedding_model IS '生成向量的 embedding 模型名';
COMMENT ON COLUMN kb_chunk_embedding.dimension IS '向量维度，当前 1024';

CREATE INDEX IF NOT EXISTS idx_kb_chunk_embedding_document_id
    ON kb_chunk_embedding (document_id);

CREATE INDEX IF NOT EXISTS idx_kb_chunk_embedding_version_id
    ON kb_chunk_embedding (version_id);

CREATE INDEX IF NOT EXISTS idx_kb_chunk_embedding_doc_version_tag
    ON kb_chunk_embedding (doc_version_tag);

-- 同一 chunk 只对应一条向量；chunk_id 为 NULL 时不参与唯一约束（兼容 LangChain4j 自动插入）
CREATE UNIQUE INDEX IF NOT EXISTS uk_kb_chunk_embedding_chunk_id
    ON kb_chunk_embedding (chunk_id)
    WHERE chunk_id IS NOT NULL;
