package com.toolkit.excel.ai.advisor;

import com.toolkit.excel.ai.config.RagProperties;

import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AiAdvisorConfig {

    /**
     * RAG Advisor：自动用 VectorStore 检索并把相关片段拼进 Prompt。
     * 1.1.2 中 QuestionAnswerAdvisor 由 builder 创建（构造器包级私有，不能直接 new）。
     */
    @Bean
    public QuestionAnswerAdvisor questionAnswerAdvisor(VectorStore vectorStore,
                                                       RagProperties ragProperties) {
        return QuestionAnswerAdvisor.builder(vectorStore)
                .searchRequest(SearchRequest.builder()
                        .topK(ragProperties.getTopK())
                        .similarityThreshold(ragProperties.getSimilarityThreshold())
                        .build())
                .build();
    }
}