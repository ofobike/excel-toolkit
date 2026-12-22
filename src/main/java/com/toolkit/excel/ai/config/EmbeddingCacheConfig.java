package com.toolkit.excel.ai.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Embedding 缓存配置：
 * 直接注入 Spring AI 原生的 OpenAiEmbeddingModel，包一层 CachingEmbeddingModel 并标为 @Primary，
 * 这样 MilvusVectorStore 在生成向量时就会优先走我们的 Redis 缓存。
 */
@Configuration
public class EmbeddingCacheConfig {

    @Bean
    @Primary
    public EmbeddingModel cachingEmbeddingModel(
            OpenAiEmbeddingModel openAiEmbeddingModel,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            @Value("${spring.ai.openai.embedding.options.model:text-embedding-v3}") String modelName) {
        return new CachingEmbeddingModel(openAiEmbeddingModel, redisTemplate, objectMapper, modelName);
    }
}
