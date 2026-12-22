-- V2: 为 RAG 知识库表增加部分唯一索引（Partial Unique Index）
-- 注意：使用 WHERE 条件避免与软删除（status = 'DELETED'）或历史版本冲突

-- 1. 同一租户 + 同一知识库下，ACTIVE 状态的文档标题唯一
CREATE UNIQUE INDEX IF NOT EXISTS uk_kb_document_active_title
    ON kb_document (tenant_id, kb_id, title)
    WHERE status = 'ACTIVE';

-- 2. 同一文档下，READY 状态的内容哈希唯一（防止并发重复入库相同内容）
CREATE UNIQUE INDEX IF NOT EXISTS uk_kb_doc_version_ready_hash
    ON kb_document_version (document_id, content_hash)
    WHERE status = 'READY';
