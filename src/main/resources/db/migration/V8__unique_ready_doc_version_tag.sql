-- V8: 同一文档同一业务版本标签下，最多只能存在一个 READY 版本
-- 配合 Lc4jRagIngestService 的幂等逻辑：同 title + version 内容变化时新建 READY 版本，旧版本再标记 DELETED
CREATE UNIQUE INDEX IF NOT EXISTS uk_kb_doc_version_ready_tag
    ON kb_document_version (document_id, doc_version_tag)
    WHERE status = 'READY' AND doc_version_tag IS NOT NULL;
