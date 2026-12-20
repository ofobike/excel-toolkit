package com.toolkit.excel.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AiChatConfig {

    /**
     * 会话记忆：基于 Redis 仓储 + 滑动窗口限制保留消息条数。
     * 仅供多轮会话接口按需挂载，不在 ChatClient 上全局注册。
     */
    @Bean
    public ChatMemory chatMemory(ChatMemoryRepository repository, AiChatProperties properties) {
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(repository)
                .maxMessages(properties.getMemory().getMaxMessages())
                .build();
    }

    /**
     * ChatClient 只设置系统提示词。
     * 不在这里注册 MessageChatMemoryAdvisor，避免单轮问答也被强制要求 conversationId；
     * 多轮会话由 AiChatService 在每次调用时显式挂载 advisor。
     */
    @Bean
    public ChatClient chatClient(ChatClient.Builder builder, AiChatProperties properties) {
        return builder.defaultSystem(properties.getSystemPrompt())
                .build();
    }
}
