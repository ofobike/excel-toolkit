package com.toolkit.excel.langchain4j.service.rag;

import com.toolkit.excel.ai.config.AiChatProperties;
import com.toolkit.excel.langchain4j.memory.RedisLc4jChatMemoryStore;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * RAG 多轮会话记忆服务。
 *
 * <p>复用 LangChain4j 已有的 Redis 会话记忆存储：
 * {@code lc4j:chat:memory:{conversationId}}，因此 RAG 查询和普通会话共享同一套
 * Redis 记忆、TTL 和滑动窗口配置；同时也能复用现有的历史查询/清空接口。</p>
 *
 * <p>记忆只保存最近的 user/assistant 消息，超过 {@code app.ai.memory.max-messages}
 * 时按滑动窗口裁剪。Redis 读写失败只记录告警，不影响 RAG 单轮链路。</p>
 */
@Service
public class Lc4jRagMemoryService {

    private static final Logger log = LoggerFactory.getLogger(Lc4jRagMemoryService.class);

    private static final Pattern CONVERSATION_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    private static final int MAX_PROMPT_HISTORY_MESSAGES = 8;
    private static final int MAX_PROMPT_MESSAGE_CHARS = 300;

    private final RedisLc4jChatMemoryStore chatMemoryStore;
    private final AiChatProperties aiChatProperties;

    public Lc4jRagMemoryService(RedisLc4jChatMemoryStore chatMemoryStore,
                                AiChatProperties aiChatProperties) {
        this.chatMemoryStore = chatMemoryStore;
        this.aiChatProperties = aiChatProperties;
    }

    /**
     * 校验并归一化 conversationId；不传或空白表示本次仍按单轮 RAG 处理。
     */
    public String normalizeConversationId(String conversationId) {
        if (conversationId == null || conversationId.isBlank()) {
            return null;
        }
        String cid = conversationId.trim();
        if (!CONVERSATION_ID_PATTERN.matcher(cid).matches()) {
            throw new IllegalArgumentException("conversationId 只能包含字母、数字、下划线和连字符，长度 1-64");
        }
        return cid;
    }

    /**
     * 读取会话历史。只返回 user/assistant 消息，避免系统消息或空消息进入改写 Prompt。
     * Redis 异常时返回空历史，让 RAG 退化为单轮查询，不阻断主流程。
     */
    public List<ChatMessage> loadHistory(String conversationId) {
        if (conversationId == null) {
            return List.of();
        }
        try {
            List<ChatMessage> messages = chatMemoryStore.getMessages(conversationId);
            if (messages == null || messages.isEmpty()) {
                return List.of();
            }
            List<ChatMessage> history = messages.stream()
                    .filter(m -> m instanceof UserMessage || m instanceof AiMessage)
                    .toList();
            log.info("[LC4J_RAG_MEMORY] 加载会话历史 conversationId={} messages={}", conversationId, history.size());
            return history;
        } catch (RuntimeException e) {
            log.warn("[LC4J_RAG_MEMORY] 加载会话历史失败，本次按无历史处理 conversationId={} error={}",
                    conversationId, e.getMessage());
            return List.of();
        }
    }

    /**
     * 把本轮 user/assistant 消息追加到 Redis，并按 max-messages 做滑动窗口裁剪。
     * 写入采用整体覆盖 ChatMemoryStore 的既有语义，调用方需按 conversationId 加锁。
     */
    public void saveTurn(String conversationId, String question, String answer) {
        if (conversationId == null) {
            return;
        }
        try {
            List<ChatMessage> messages = new ArrayList<>(chatMemoryStore.getMessages(conversationId));
            int maxMessages = Math.max(2, aiChatProperties.getMemory().getMaxMessages());
            int keepExisting = Math.max(0, maxMessages - 2);
            if (messages.size() > keepExisting) {
                messages = new ArrayList<>(messages.subList(messages.size() - keepExisting, messages.size()));
            }
            messages.add(UserMessage.from(question));
            messages.add(AiMessage.from(answer == null ? "" : answer));
            chatMemoryStore.updateMessages(conversationId, messages);
            log.info("[LC4J_RAG_MEMORY] 保存本轮对话 conversationId={} totalMessages={} question={} answerLength={}",
                    conversationId, messages.size(), abbreviate(question, 120),
                    answer == null ? 0 : answer.length());
        } catch (RuntimeException e) {
            log.warn("[LC4J_RAG_MEMORY] 保存会话记忆失败，不影响本次响应 conversationId={} error={}",
                    conversationId, e.getMessage());
        }
    }

    /**
     * 把最近历史整理成 Prompt 文本，限制消息条数和单条长度，防止上下文无限膨胀。
     */
    public static String formatHistory(List<ChatMessage> history) {
        if (history == null || history.isEmpty()) {
            return "";
        }
        int from = Math.max(0, history.size() - MAX_PROMPT_HISTORY_MESSAGES);
        StringBuilder builder = new StringBuilder();
        for (ChatMessage message : history.subList(from, history.size())) {
            if (message instanceof UserMessage user) {
                String text = user.singleText();
                if (text != null && !text.isBlank()) {
                    builder.append("用户：").append(abbreviate(text, MAX_PROMPT_MESSAGE_CHARS)).append('\n');
                }
            } else if (message instanceof AiMessage ai) {
                String text = ai.text();
                if (text != null && !text.isBlank()) {
                    builder.append("助手：").append(abbreviate(text, MAX_PROMPT_MESSAGE_CHARS)).append('\n');
                }
            }
        }
        return builder.toString().trim();
    }

    /**
     * 声明式 RAG 使用：把历史对话和当前问题拼成一个带上下文的用户消息。
     * 历史只用于消解指代，明确标注“不作为事实依据”，避免模型把旧回答当成新事实。
     */
    public String buildQuestionWithHistory(String question, List<ChatMessage> history) {
        String historyPrompt = formatHistory(history);
        if (historyPrompt.isBlank()) {
            return question;
        }
        return """
                最近对话（仅用于理解指代，不作为事实依据）：
                %s

                当前问题：
                %s
                """.formatted(historyPrompt, question).trim();
    }

    private static String abbreviate(String text, int maxLen) {
        if (text == null) {
            return "";
        }
        String oneLine = text.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= maxLen ? oneLine : oneLine.substring(0, maxLen) + "...";
    }
}
