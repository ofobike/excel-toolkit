package com.toolkit.excel.langchain4j.config;

import com.toolkit.excel.ai.config.AiChatProperties;
import com.toolkit.excel.langchain4j.advisor.Lc4jLoggingListener;
import com.toolkit.excel.langchain4j.service.chat.Lc4jChatAssistant;
import com.toolkit.excel.langchain4j.service.tool.Lc4jAssistantTools;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.chat.StreamingChatLanguageModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.store.memory.chat.ChatMemoryStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.List;

/**
 * LangChain4j 独立配置类：
 * 使用独立 Bean 名称（lc4jChatModel / lc4jChatAssistant），
 * 彻底避免与 Spring AI 的 openAiChatModel / openAiEmbeddingModel 发生同名 Bean 覆盖冲突。
 */
@Configuration
public class Lc4jConfig {

    @Bean("lc4jChatModel")
    public ChatLanguageModel lc4jChatModel(
            @Value("${langchain4j.open-ai.chat-model.base-url:https://tokenrhythm.studio/v1}") String baseUrl,
            @Value("${langchain4j.open-ai.chat-model.api-key:demo}") String apiKey,
            @Value("${langchain4j.open-ai.chat-model.model-name:deepseek-v4.1-flash-1017}") String modelName,
            @Value("${langchain4j.open-ai.chat-model.temperature:0.2}") Double temperature) {
        return OpenAiChatModel.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .modelName(modelName)
                .temperature(temperature)
                .timeout(Duration.ofSeconds(60))
                .build();
    }

    @Bean("lc4jStreamingChatModel")
    public StreamingChatLanguageModel lc4jStreamingChatModel(
            @Value("${langchain4j.open-ai.chat-model.base-url:https://tokenrhythm.studio/v1}") String baseUrl,
            @Value("${langchain4j.open-ai.chat-model.api-key:demo}") String apiKey,
            @Value("${langchain4j.open-ai.chat-model.model-name:deepseek-v4.1-flash-1017}") String modelName,
            @Value("${langchain4j.open-ai.chat-model.temperature:0.2}") Double temperature,
            Lc4jLoggingListener lc4jLoggingListener) {
        return OpenAiStreamingChatModel.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .modelName(modelName)
                .temperature(temperature)
                .listeners(List.of(lc4jLoggingListener)) // 挂载日志与顺序追踪监听器
                .timeout(Duration.ofSeconds(60))
                .build();
    }


    @Bean("lc4jChatAssistant")
    public Lc4jChatAssistant lc4jChatAssistant(
            @Qualifier("lc4jChatModel") ChatLanguageModel lc4jChatModel,
            @Qualifier("lc4jStreamingChatModel") StreamingChatLanguageModel lc4jStreamingChatModel,
            AiChatProperties properties,
            Lc4jAssistantTools lc4jAssistantTools,
            ChatMemoryStore lc4jChatMemoryStore) {
        int maxMessages = Math.max(2, properties.getMemory().getMaxMessages());
        return AiServices.builder(Lc4jChatAssistant.class)
                .chatLanguageModel(lc4jChatModel)
                .streamingChatLanguageModel(lc4jStreamingChatModel)
                .tools(lc4jAssistantTools)
                .chatMemoryProvider(memoryId -> MessageWindowChatMemory.builder()
                        .id(memoryId)
                        .maxMessages(maxMessages)
                        .chatMemoryStore(lc4jChatMemoryStore)
                        .build())
                .systemMessageProvider(memoryId -> properties.getSystemPrompt()
                        .replace("{role}", properties.getRole())
                        .replace("{style}", properties.getStyle()))
                .build();
    }
}
