package com.toolkit.excel.service;

import com.toolkit.excel.entity.ChatMessage;
import com.toolkit.excel.entity.ChatSessionResponse;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class AiChatService {

    /** conversationId 合法格式：1-64 位字母、数字、下划线或连字符，防止非法 key 写入 Redis */
    private static final Pattern CONVERSATION_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");

    private final ChatClient chatClient;
    private final ChatMemory chatMemory;
    /** 会话记忆 advisor 仅由多轮接口显式挂载，不注册为 Bean，避免污染单轮问答 */
    private final MessageChatMemoryAdvisor memoryAdvisor;

    public AiChatService(ChatClient chatClient, ChatMemory chatMemory) {
        this.chatClient = chatClient;
        this.chatMemory = chatMemory;
        this.memoryAdvisor = MessageChatMemoryAdvisor.builder(chatMemory).build();
    }

    /**
     * 单轮问答：不挂载会话记忆 advisor，不使用也不产生 conversationId。
     *
     * @param question 用户问题
     * @return AI 回答
     */
    public String chat(String question) {
        return chatClient.prompt()
                .user(question)
                .call()
                .content();
    }

    /**
     * 多轮问答：conversationId 为空时新建会话；非空时携带历史上下文。
     * 通过 advisors(memoryAdvisor) 挂载会话记忆，并传入 ChatMemory.CONVERSATION_ID 指定会话。
     */
    public ChatSessionResponse chatInSession(String conversationId, String question) {
        String cid = normalizeConversationId(conversationId);
        String answer = chatClient.prompt()
                .advisors(memoryAdvisor)
                .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, cid))
                .user(question)
                .call()
                .content();
        return new ChatSessionResponse(cid, question, answer);
    }

    /**
     * 查询会话历史（仅返回用户和助手消息）
     */
    public List<ChatMessage> history(String conversationId) {
        String cid = validateConversationId(conversationId);
        return chatMemory.get(cid).stream()
                .filter(m -> m.getMessageType() == MessageType.USER
                        || m.getMessageType() == MessageType.ASSISTANT)
                .map(m -> new ChatMessage(m.getMessageType().name(), m.getText()))
                .toList();
    }

    /**
     * 清空会话记忆
     */
    public void clear(String conversationId) {
        chatMemory.clear(validateConversationId(conversationId));
    }

    /**
     * conversationId 为空时生成新会话 ID，否则校验格式。
     */
    private String normalizeConversationId(String conversationId) {
        if (conversationId == null || conversationId.isBlank()) {
            return UUID.randomUUID().toString().replace("-", "");
        }
        return validateConversationId(conversationId);
    }

    /**
     * 校验 conversationId 非空且符合格式要求。
     */
    private String validateConversationId(String conversationId) {
        if (conversationId == null || !CONVERSATION_ID_PATTERN.matcher(conversationId).matches()) {
            throw new IllegalArgumentException("conversationId 只能包含字母、数字、下划线和连字符，长度 1-64");
        }
        return conversationId;
    }

    /**
     * 单轮流式问答：返回文本增量流，不挂记忆 advisor
     */
    public Flux<String> streamChat(String question) {
        return chatClient.prompt()
                .user(question)
                .stream()
                .content();
    }

    /**
     * 多轮流式问答：返回会话 ID + 文本增量流；未传 conversationId 时生成新会话
     */
    public StreamSession streamInSession(String conversationId, String question) {
        String cid = normalizeConversationId(conversationId);
        Flux<String> flux = chatClient.prompt()
                .advisors(memoryAdvisor)
                .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, cid))
                .user(question)
                .stream()
                .content();
        return new StreamSession(cid, flux);
    }

    /** 流式会话封装：会话 ID 与增量文本流 */
    public record StreamSession(String conversationId, Flux<String> deltaFlux) {
    }
}
