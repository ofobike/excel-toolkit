package com.toolkit.excel.ai.config;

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

    private int chunkSize = 400;
    private int topK = 4;
    /** 第一道闸：粗筛相似度阈值（低于它的片段直接丢弃） */
    private double similarityThreshold = 0.5;
    private int maxContextChars = 4000;
    private int snippetLength = 200;
    private int embeddingBatchSize = 20;

    /** 第一道闸：粗筛召回的候选数量（rerank 输入） */
    private int candidateTopK = 10;

    /** 第二道闸：rerank 精排开关 */
    private boolean rerankEnabled = true;

    /** 第二道闸：精排后最终保留条数 */
    private int rerankTopK = 4;

    /** 远程 rerank 服务地址（POST /rerank）；为空时走本地 rerank 兜底 */
    private String rerankUrl = "";

    /** rerank 模型名 */
    private String rerankModel = "";

    /** rerank API Key */
    private String rerankApiKey = "";

    /** 查询改写开关：检索喂改写句，生成喂原话 */
    private boolean queryRewriteEnabled = true;
}