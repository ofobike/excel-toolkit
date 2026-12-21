package com.toolkit.excel.ai.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AiChatConfig {

    @Bean
    public ChatMemory chatMemory(ChatMemoryRepository repository, AiChatProperties properties) {
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(repository)
                .maxMessages(properties.getMemory().getMaxMessages())
                .build();
    }

    /**
     * 只创建 ChatClient，不在这里 defaultSystem：
     * system prompt 和 temperature 改为每次请求时从 AiChatProperties 读取，
     * 这样 Nacos 动态修改后不需要重启服务。
     */
    @Bean
    public ChatClient chatClient(ChatClient.Builder builder) {
        return builder.build();
    }
}