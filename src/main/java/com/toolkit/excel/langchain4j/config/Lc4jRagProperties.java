package com.toolkit.excel.langchain4j.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.stereotype.Component;

/**
 * LangChain4j RAG 参数，绑定 Nacos 的 lc4j.rag.*。
 * 与 Spring AI 的 app.rag.* 隔离，避免两套 RAG 配置互相影响。
 */
@Data
@Component
@RefreshScope
@ConfigurationProperties(prefix = "lc4j.rag")
public class Lc4jRagProperties {

    /** pgvector 配置 */
    private Pgvector pgvector = new Pgvector();

    /** 离线入库切片大小（LangChain4j 按字符切分） */
    private int chunkSize = 400;

    /** 切片重叠字符数 */
    private int chunkOverlap = 0;

    /** 单次 embedding 批量大小（供应商限制 <=25） */
    private int embeddingBatchSize = 20;

    /** 默认最终返回条数 */
    private int topK = 4;

    /** 允许的最大 topK */
    private int maxTopK = 20;

    /** 默认相似度阈值 */
    private double minScore = 0.4;

    /** 第一道闸：粗筛候选数量 */
    private int candidateTopK = 20;

    /** 是否开启混合检索：向量 + PostgreSQL 关键词 */
    private boolean hybridEnabled = true;

    /** 关键词检索候选数量 */
    private int keywordTopK = 20;

    /** 融合权重：向量分权重 */
    private double vectorWeight = 0.7;

    /** 融合权重：关键词分权重 */
    private double keywordWeight = 0.3;

    /** 第二道闸：rerank 开关 */
    private boolean rerankEnabled = false;

    /** 远程 rerank 地址 */
    private String rerankUrl = "";

    /** rerank 模型名 */
    private String rerankModel = "";

    /** rerank API Key */
    private String rerankApiKey = "";

    /** 查询改写开关 */
    private boolean queryRewriteEnabled = false;

    /** 最大上下文字符数 */
    private int maxContextChars = 4000;

    /** source snippet 长度 */
    private int snippetLength = 200;

    @Data
    public static class Pgvector {
        /** 向量维度，必须与 embedding 模型一致 */
        private int dimension = 1024;
    }
}
