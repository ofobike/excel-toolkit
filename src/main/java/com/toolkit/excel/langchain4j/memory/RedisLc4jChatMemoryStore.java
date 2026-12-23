package com.toolkit.excel.langchain4j.memory;

import com.toolkit.excel.ai.config.AiChatProperties;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ChatMessageDeserializer;
import dev.langchain4j.data.message.ChatMessageSerializer;
import dev.langchain4j.store.memory.chat.ChatMemoryStore;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/**
 * LangChain4j 会话记忆 Redis 存储。
 * 与 Spring AI 的 RedisChatMemoryRepository 使用不同的 key 前缀，避免序列化格式冲突。
 */
@Component
public class RedisLc4jChatMemoryStore implements ChatMemoryStore {

    private static final String KEY_PREFIX = "lc4j:chat:memory:";

    private final StringRedisTemplate redisTemplate;
    private final Duration ttl;

    public RedisLc4jChatMemoryStore(StringRedisTemplate redisTemplate,
                                    AiChatProperties properties) {
        this.redisTemplate = redisTemplate;
        this.ttl = properties.getMemory().getTtl();
    }

    @Override
    public List<ChatMessage> getMessages(Object memoryId) {
        String json = redisTemplate.opsForValue().get(key(memoryId));
        if (json == null || json.isBlank()) {
            return List.of();
        }
        return ChatMessageDeserializer.messagesFromJson(json);
    }

    @Override
    public void updateMessages(Object memoryId, List<ChatMessage> messages) {
        if (messages == null || messages.isEmpty()) {
            deleteMessages(memoryId);
            return;
        }
        String json = ChatMessageSerializer.messagesToJson(messages);
        redisTemplate.opsForValue().set(key(memoryId), json, ttl);
    }

    @Override
    public void deleteMessages(Object memoryId) {
        redisTemplate.delete(key(memoryId));
    }

    private String key(Object memoryId) {
        return KEY_PREFIX + memoryId;
    }
}
