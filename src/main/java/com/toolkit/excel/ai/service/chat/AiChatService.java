package com.toolkit.excel.ai.service.chat;

import com.toolkit.excel.ai.config.AiChatProperties;
import com.toolkit.excel.ai.advisor.AiLoggingAdvisor;
import com.toolkit.excel.ai.advisor.AiStreamLoggingAdvisor;
import com.toolkit.excel.ai.advisor.AiTraceAdvisor;
import com.toolkit.excel.ai.advisor.PromptSafetyAdvisor;
import com.toolkit.excel.ai.security.PromptSecurityGuard;
import com.toolkit.excel.ai.entity.ChatMessage;
import com.toolkit.excel.ai.dto.response.ChatSessionResponse;
import com.toolkit.excel.ai.entity.PersonInfo;
import com.toolkit.excel.ai.service.tool.AssistantTools;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

@Service
public class AiChatService {

    private static final Logger log = LoggerFactory.getLogger(AiChatService.class);

    /** conversationId 合法格式：1-64 位字母、数字、下划线或连字符，防止非法 key 写入 Redis */
    private static final Pattern CONVERSATION_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");

    private final ChatClient chatClient;
    private final ChatMemory chatMemory;
    private final MessageChatMemoryAdvisor memoryAdvisor;
    private final AiChatProperties properties;
    private final TokenUsageTracker usageTracker;
    private final AssistantTools assistantTools;
    private final AiLoggingAdvisor aiLoggingAdvisor;
    private final AiTraceAdvisor aiTraceAdvisor;
    private final AiStreamLoggingAdvisor aiStreamLoggingAdvisor;
    private final QuestionAnswerAdvisor questionAnswerAdvisor;
    private final AiMetricsTracker metricsTracker;
    private final PromptSecurityGuard promptSecurityGuard;
    private final PromptSafetyAdvisor promptSafetyAdvisor;

    public AiChatService(ChatClient chatClient,
                         ChatMemory chatMemory,
                         AiChatProperties properties,
                         TokenUsageTracker usageTracker,
                         AssistantTools assistantTools,
                         AiLoggingAdvisor aiLoggingAdvisor,
                         AiTraceAdvisor aiTraceAdvisor,
                         AiStreamLoggingAdvisor aiStreamLoggingAdvisor,
                         QuestionAnswerAdvisor questionAnswerAdvisor,
                         AiMetricsTracker metricsTracker,
                         PromptSecurityGuard promptSecurityGuard,
                         PromptSafetyAdvisor promptSafetyAdvisor) {
        this.chatClient = chatClient;
        this.chatMemory = chatMemory;
        this.memoryAdvisor = MessageChatMemoryAdvisor.builder(chatMemory).build();
        this.properties = properties;
        this.usageTracker = usageTracker;
        this.assistantTools = assistantTools;
        this.aiLoggingAdvisor = aiLoggingAdvisor;
        this.aiTraceAdvisor = aiTraceAdvisor;
        this.aiStreamLoggingAdvisor = aiStreamLoggingAdvisor;
        this.questionAnswerAdvisor = questionAnswerAdvisor;
        this.metricsTracker = metricsTracker;
        this.promptSecurityGuard = promptSecurityGuard;
        this.promptSafetyAdvisor = promptSafetyAdvisor;
    }

    /**
     * 统一构建 Prompt：system 角色模板 + user 模板 + 温度
     */
    private ChatClient.ChatClientRequestSpec buildPrompt(String question) {
        return chatClient.prompt()
                .system(s -> s.text(properties.getSystemPrompt())
                        .param("role", properties.getRole())
                        .param("style", properties.getStyle()))
                .user(u -> u.text(properties.getUserTemplate())
                        .param("question", question))
                .advisors(promptSafetyAdvisor)
                .options(ChatOptions.builder()
                        .temperature(properties.getTemperature())
                        .build());
    }

    /** 单轮问答 */
    public String chat(String question) {
        long start = System.currentTimeMillis();
        ChatResponse response = executeWithRetry("chat",
                () -> buildPrompt(question).call().chatResponse());
        recordUsage("chat", response, System.currentTimeMillis() - start);
        return response.getResult().getOutput().getText();
    }

    /** 多轮问答（手工挂载记忆 Advisor） */
    public ChatSessionResponse chatInSession(String conversationId, String question) {
        String cid = normalizeConversationId(conversationId);
        long start = System.currentTimeMillis();
        ChatResponse response = executeWithRetry("session",
                () -> buildPrompt(question)
                        .advisors(memoryAdvisor)
                        .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, cid))
                        .call()
                        .chatResponse());
        recordUsage("session", response, System.currentTimeMillis() - start);
        String answer = response.getResult().getOutput().getText();
        return new ChatSessionResponse(cid, question, answer);
    }

    /**
     * Advisor 组合练习：日志 + 顺序追踪 + 会话记忆 + RAG 检索增强
     */
    public ChatSessionResponse chatWithAdvisors(String conversationId, String question) {
        String cid = normalizeConversationId(conversationId);
        long start = System.currentTimeMillis();

        ChatResponse response = executeWithRetry("advisors", () -> chatClient.prompt()
                .system("""
                        你是知识库问答助手，回答简洁，使用中文，不要编造资料外内容。
                        """)
                .user(question)
                .advisors(promptSafetyAdvisor, aiLoggingAdvisor, aiTraceAdvisor, memoryAdvisor, questionAnswerAdvisor)
                .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, cid))
                .options(ChatOptions.builder()
                        .temperature(0.2)
                        .build())
                .call()
                .chatResponse());

        recordUsage("advisors", response, System.currentTimeMillis() - start);
        String answer = response.getResult().getOutput().getText();
        return new ChatSessionResponse(cid, question, answer);
    }

    /** 查询会话历史 */
    public List<ChatMessage> history(String conversationId) {
        String cid = validateConversationId(conversationId);
        return chatMemory.get(cid).stream()
                .filter(m -> m.getMessageType() == MessageType.USER
                        || m.getMessageType() == MessageType.ASSISTANT)
                .map(m -> new ChatMessage(m.getMessageType().name(), m.getText()))
                .toList();
    }

    /** 清空会话记忆 */
    public void clear(String conversationId) {
        chatMemory.clear(validateConversationId(conversationId));
    }

    private String normalizeConversationId(String conversationId) {
        if (conversationId == null || conversationId.isBlank()) {
            return UUID.randomUUID().toString().replace("-", "");
        }
        return validateConversationId(conversationId);
    }

    private String validateConversationId(String conversationId) {
        if (conversationId == null || !CONVERSATION_ID_PATTERN.matcher(conversationId).matches()) {
            throw new IllegalArgumentException("conversationId 只能包含字母、数字、下划线和连字符，长度 1-64");
        }
        return conversationId;
    }

    /** 单轮流式问答：挂流式日志 Advisor */
    public Flux<String> streamChat(String question) {
        promptSecurityGuard.assertSafeUserInput(question);
        long start = System.currentTimeMillis();
        return buildPrompt(question)
                .advisors(aiStreamLoggingAdvisor)
                .stream()
                .chatResponse()
                .timeout(properties.getStreamTimeout())
                .doOnNext(resp -> recordUsageIfPresent("stream", resp, System.currentTimeMillis() - start))
                .map(this::extractChunkText)
                .filter(text -> !text.isEmpty());
    }

    /** 多轮流式问答：挂流式日志 Advisor + 记忆 Advisor */
    public StreamSession streamInSession(String conversationId, String question) {
        promptSecurityGuard.assertSafeUserInput(question);
        String cid = normalizeConversationId(conversationId);
        long start = System.currentTimeMillis();
        Flux<String> flux = buildPrompt(question)
                .advisors(aiStreamLoggingAdvisor)
                .advisors(memoryAdvisor)
                .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, cid))
                .stream()
                .chatResponse()
                .timeout(properties.getStreamTimeout())
                .doOnNext(resp -> recordUsageIfPresent("session-stream", resp, System.currentTimeMillis() - start))
                .map(this::extractChunkText)
                .filter(text -> !text.isEmpty());
        return new StreamSession(cid, flux);
    }

    /** 提取流式 chunk 文本：result/output/text 任一为空时返回 ""，避免 Reactor map 返回 null */
    private String extractChunkText(ChatResponse response) {
        if (response == null || response.getResult() == null || response.getResult().getOutput() == null) {
            return "";
        }
        String text = response.getResult().getOutput().getText();
        return text == null ? "" : text;
    }

    /** 流式会话封装 */
    public record StreamSession(String conversationId, Flux<String> deltaFlux) {
    }

    /** 结构化输出方式 1 */
    public PersonInfo extractPerson(String question) {
        return chatClient.prompt()
                .system("""
                        你是信息抽取助手，只根据用户提供的文本抽取信息。
                        规则：
                        1. 只返回符合要求的 JSON；
                        2. 无法判断的字段返回 null，不要编造；
                        3. 年龄必须是数字，爱好是字符串数组。
                        """)
                .user(question)
                .call()
                .entity(PersonInfo.class);
    }

    /** 结构化输出方式 2 */
    public List<PersonInfo> extractPersons(String question) {
        return chatClient.prompt()
                .system("""
                        你是信息抽取助手，请从文本中抽取所有人物信息，返回 JSON 数组。
                        无法判断的字段返回 null，不要编造。
                        """)
                .user(question)
                .call()
                .entity(new ParameterizedTypeReference<List<PersonInfo>>() {});
    }

    /** 结构化输出方式 3 */
    public PersonInfo extractPersonWithConverter(String question) {
        BeanOutputConverter<PersonInfo> converter = new BeanOutputConverter<>(PersonInfo.class);

        String raw = chatClient.prompt()
                .system(s -> s.text("""
                        你是信息抽取助手。只输出 JSON，不要 Markdown 代码块，不要解释。
                        请严格按以下格式说明输出：
                        {format}
                        """).param("format", converter.getFormat()))
                .user(question)
                .call()
                .content();

        try {
            return converter.convert(raw);
        } catch (Exception e) {
            throw new IllegalArgumentException("模型返回内容无法解析为结构化数据，请重试");
        }
    }

    /** 工具调用问答：挂日志 Advisor + 顺序追踪 Advisor */
    public String chatWithTools(String question) {
        long start = System.currentTimeMillis();

        ChatResponse response = executeWithRetry("tools", () -> chatClient.prompt()
                .system("""
                        你是一个可以调用工具的助手。
                        根据用户问题，必要时调用可用工具获取信息，再基于工具结果回答。
                        不要编造工具没有返回的数据；回答简洁，使用中文。
                        """)
                .user(question)
                .advisors(promptSafetyAdvisor, aiLoggingAdvisor, aiTraceAdvisor)
                .tools(assistantTools)
                .options(ChatOptions.builder()
                        .temperature(0.2)
                        .build())
                .call()
                .chatResponse());

        recordUsage("tools", response, System.currentTimeMillis() - start);
        return response.getResult().getOutput().getText();
    }

    // ==================== 重试 & Token 统计 ====================

    private boolean isRetryable(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof ResourceAccessException
                    || current instanceof java.net.SocketTimeoutException
                    || current instanceof java.net.ConnectException) {
                return true;
            }
            if (current instanceof RestClientResponseException rce) {
                int status = rce.getStatusCode().value();
                if (status == 429 || status >= 500) {
                    return true;
                }
            }
            String msg = current.getMessage();
            if (msg != null && (msg.contains("429") || msg.contains("timeout")
                    || msg.contains("Too Many Requests"))) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private <T> T executeWithRetry(String scene, Supplier<T> action) {
        AiChatProperties.Retry cfg = properties.getRetry();
        int maxAttempts = Math.max(1, cfg.getMaxAttempts());
        long backoff = Math.max(0, cfg.getBackoffMillis());

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                return action.get();
            } catch (RuntimeException e) {
                if (attempt >= maxAttempts || !isRetryable(e)) {
                    metricsTracker.recordAiError(scene);
                    log.warn("[AI_RETRY] scene={} 停止重试 attempt={}/{} error={}",
                            scene, attempt, maxAttempts, e.getMessage());
                    throw e;
                }
                log.warn("[AI_RETRY] scene={} attempt={}/{} 失败，{}ms 后重试 error={}",
                        scene, attempt, maxAttempts, backoff, e.getMessage());
                try {
                    Thread.sleep(backoff);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
                backoff = backoff * 2;
            }
        }
        throw new IllegalStateException("重试逻辑异常");
    }

    private void recordUsage(String scene, ChatResponse response, long costMs) {
        Usage usage = (response != null && response.getMetadata() != null)
                ? response.getMetadata().getUsage() : null;
        if (usage != null) {
            usageTracker.record(scene, usage);
        }
        metricsTracker.recordAiCall(scene, costMs);
        log.info("[AI_CALL] scene={} cost={}ms", scene, costMs);
    }

    private void recordUsageIfPresent(String scene, ChatResponse response, long costMs) {
        if (response == null || response.getMetadata() == null) return;
        Usage usage = response.getMetadata().getUsage();
        if (usage == null) return;

        long total = toLong(usage.getTotalTokens());
        if (total <= 0) return;

        usageTracker.record(scene, usage);
        metricsTracker.recordAiCall(scene, costMs);
        log.info("[AI_CALL] scene={} cost={}ms", scene, costMs);
    }

    private long toLong(Object value) {
        return value instanceof Number n ? n.longValue() : 0L;
    }
}