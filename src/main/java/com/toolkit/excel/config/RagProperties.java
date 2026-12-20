package com.toolkit.excel.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.stereotype.Component;

/**
 * RAG 参数，绑定 Nacos 的 app.rag.*
 */
@Data
@Component
@RefreshScope
@ConfigurationProperties(prefix = "app.rag")
public class RagProperties {

    /** 每个 chunk 的目标 token 数 */
    private int chunkSize = 400;

    /** 向量检索返回条数 */
    private int topK = 4;

    /** 相似度阈值（0~1，低于它的片段被过滤） */
    private double similarityThreshold = 0.5;

    /** 拼进 Prompt 的上下文最大字符数 */
    private int maxContextChars = 4000;

    /** sources 里 snippet 的最大字符数 */
    private int snippetLength = 200;

    /** 单次 embedding 请求最多提交的 chunk 数（平台限制 20） */
    private int embeddingBatchSize = 20;
}