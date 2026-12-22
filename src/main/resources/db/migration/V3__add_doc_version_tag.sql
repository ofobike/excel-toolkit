-- V3: 为 kb_document_version 增加独立业务版本标签字段 doc_version_tag，不再借用 kb_id
ALTER TABLE kb_document_version
    ADD COLUMN IF NOT EXISTS doc_version_tag VARCHAR(64);

CREATE INDEX IF NOT EXISTS idx_kb_doc_version_tag
    ON kb_document_version (document_id, doc_version_tag);
