-- V5: 启用 pgvector 扩展（供 LangChain4j RAG 学习模块使用）
-- 需要 pgvector/pgvector:pg16 镜像；官方 postgres:16-alpine 不包含 vector 扩展
CREATE EXTENSION IF NOT EXISTS vector;
