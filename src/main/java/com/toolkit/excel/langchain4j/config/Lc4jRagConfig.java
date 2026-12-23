package com.toolkit.excel.langchain4j.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.pgvector.DefaultMetadataStorageConfig;
import dev.langchain4j.store.embedding.pgvector.MetadataStorageMode;
import dev.langchain4j.store.embedding.pgvector.PgVectorEmbeddingStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import javax.sql.DataSource;
import java.time.Duration;
import java.util.List;

/**
 * LangChain4j RAG 配置：EmbeddingModel + pgvector EmbeddingStore
 * 表结构由 Flyway V6/V7 创建，关闭自动建表/自动索引。
 */
@Configuration
public class Lc4jRagConfig {

    @Bean("lc4jEmbeddingModel")
    public EmbeddingModel lc4jEmbeddingModel(
            @Value("${langchain4j.open-ai.embedding-model.base-url:https://tokenrhythm.studio/v1}") String baseUrl,
            @Value("${langchain4j.open-ai.embedding-model.api-key:demo}") String apiKey,
            @Value("${langchain4j.open-ai.embedding-model.model-name:qwen3.7-text-embedding-flash}") String modelName,
            Lc4jRagProperties ragProperties,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper) {
        int dimension = ragProperties.getPgvector().getDimension();
        EmbeddingModel remoteModel = OpenAiEmbeddingModel.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .modelName(modelName)
                .timeout(Duration.ofSeconds(60))
                // 失败重试 + 单次请求批量 embedding，避免大文档逐片调用触发供应商限流；
                // 供应商限制单次 batch 不能超过 25，这里取 20 留余量
                .maxRetries(5)
                .maxSegmentsPerBatch(ragProperties.getEmbeddingBatchSize())
                .build();
        // LangChain4j 使用独立缓存前缀 lc4j:emb:，与 Spring AI 的 rag:emb: 隔离
        return new Lc4jCachingEmbeddingModel(remoteModel, redisTemplate, objectMapper, modelName, dimension);
    }

    @Bean("lc4jEmbeddingStore")
    public EmbeddingStore<TextSegment> lc4jEmbeddingStore(
            DataSource dataSource,
            Lc4jRagProperties ragProperties) {
        int dimension = ragProperties.getPgvector().getDimension();
        return PgVectorEmbeddingStore.datasourceBuilder()
                .datasource(dataSource)
                .table("kb_chunk_embedding")
                .dimension(dimension)
                .createTable(false)
                .useIndex(false)
                .metadataStorageConfig(DefaultMetadataStorageConfig.builder()
                        .storageMode(MetadataStorageMode.COMBINED_JSONB)
                        .columnDefinitions(List.of("metadata JSONB NULL"))
                        .indexes(List.of())
                        .indexType("BTREE")
                        .build())
                .build();
    }
}