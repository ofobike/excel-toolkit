package com.toolkit.excel.ai.memory;

import com.toolkit.excel.ai.config.AiChatProperties;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.messages.*;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@Repository
public class RedisChatMemoryRepository implements ChatMemoryRepository {

    private static final String KEY_PREFIX = "ai:chat:memory";
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final Duration ttl;

    public RedisChatMemoryRepository(StringRedisTemplate redisTemplate,
                                     ObjectMapper objectMapper,
                                     AiChatProperties properties) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.ttl = properties.getMemory().getTtl();
    }

    @Override
    public List<String> findConversationIds() {
        List<String> ids = new ArrayList<>();
        ScanOptions options = ScanOptions.scanOptions().match(KEY_PREFIX + "*").count(100).build();
        try (Cursor<String> cursor = redisTemplate.scan(options)) {
            while (cursor.hasNext()) {
                ids.add(cursor.next().substring(KEY_PREFIX.length()));
            }
        }
        return ids;
    }

    @Override
    public List<Message> findByConversationId(String conversationId) {
        String json = redisTemplate.opsForValue().get(key(conversationId));
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            StoredMessage[] stored = objectMapper.readValue(json, StoredMessage[].class);
            return Arrays.stream(stored).map(this::toMessage).toList();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("会话记忆解析失败: " + conversationId, e);
        }
    }

    @Override
    public void saveAll(String conversationId, List<Message> messages) {
        if (messages == null || messages.isEmpty()) {
            deleteByConversationId(conversationId);
            return;
        }
        try {
            List<StoredMessage> stored = messages.stream().map(this::toStoredMessage).toList();
            redisTemplate.opsForValue().set(key(conversationId), objectMapper.writeValueAsString(stored), ttl);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("会话记忆保存失败: " + conversationId, e);
        }
    }

    @Override
    public void deleteByConversationId(String conversationId) {
        redisTemplate.delete(key(conversationId));
    }

    private String key(String conversationId) {
        return KEY_PREFIX + conversationId;
    }

    private StoredMessage toStoredMessage(Message message) {
        return new StoredMessage(message.getMessageType().name(), message.getText());
    }

    private Message toMessage(StoredMessage stored) {
        return switch (MessageType.valueOf(stored.role())) {
            case USER -> new UserMessage(stored.content());
            case ASSISTANT -> new AssistantMessage(stored.content());
            case SYSTEM -> new SystemMessage(stored.content());
            default -> throw new IllegalStateException("不支持的会话消息类型: " + stored.role());
        };
    }

    public record StoredMessage(String role, String content) {
    }
}
