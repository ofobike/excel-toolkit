package com.toolkit.excel.langchain4j.service.chat;

import com.toolkit.excel.ai.config.AiChatProperties;
import com.toolkit.excel.ai.dto.response.ChatSessionResponse;
import com.toolkit.excel.ai.entity.ChatMessage;
import com.toolkit.excel.ai.entity.PersonInfo;
import com.toolkit.excel.ai.security.PromptSecurityGuard;
import com.toolkit.excel.ai.service.chat.AiMetricsTracker;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.output.TokenUsage;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.TokenStream;
import dev.langchain4j.store.memory.chat.ChatMemoryStore;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

@Service
public class Lc4jChatService {

    private static final Pattern CONVERSATION_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");


    private static final Logger log = LoggerFactory.getLogger(Lc4jChatService.class);

    private final Lc4jChatAssistant chatAssistant;
    private final AiChatProperties properties;
    private final PromptSecurityGuard promptSecurityGuard;
    private final AiMetricsTracker metricsTracker;
    // 构造器新增参数并赋值
    private final ChatMemoryStore lc4jChatMemoryStore;
    private final RedissonClient redissonClient;

    public Lc4jChatService(Lc4jChatAssistant chatAssistant,
                           AiChatProperties properties,
                           PromptSecurityGuard promptSecurityGuard,
                           AiMetricsTracker metricsTracker,
                           ChatMemoryStore lc4jChatMemoryStore,
                           RedissonClient redissonClient) {
        this.chatAssistant = chatAssistant;
        this.properties = properties;
        this.promptSecurityGuard = promptSecurityGuard;
        this.metricsTracker = metricsTracker;
        this.lc4jChatMemoryStore = lc4jChatMemoryStore;
        this.redissonClient = redissonClient;
    }

    /**
     * 流式输出SSE
     *
     * @param question
     * @return
     */
    public Flux<String> streamChat(String question) {
        promptSecurityGuard.assertSafeUserInput(question);
        String userPrompt = properties.getUserTemplate().replace("{question}", question);
        long start = System.currentTimeMillis();

        return Flux.create(sink -> {
            TokenStream tokenStream = chatAssistant.streamChat(userPrompt);
            tokenStream
                    .onPartialResponse(sink::next)
                    .onCompleteResponse(resp -> {
                        long costMs = System.currentTimeMillis() - start;
                        metricsTracker.recordAiCall("lc4j-stream", costMs);
                        log.info("[LC4J_STREAM] cost={}ms", costMs);
                        sink.complete();
                    })
                    .onError(err -> {
                        log.error("[LC4J_STREAM] error={}", err.getMessage(), err);
                        sink.error(err);
                    })
                    .start();
        });
    }


    public String chat(String question) {
        // 1. 复用现有安全护栏（防提示词注入）
        promptSecurityGuard.assertSafeUserInput(question);

        // 2. 按 Nacos userTemplate 渲染用户问题
        String userPrompt = properties.getUserTemplate().replace("{question}", question);

        // 3. 调用 LangChain4j 代理
        long start = System.currentTimeMillis();
        Result<String> result = chatAssistant.chat(userPrompt);
        long costMs = System.currentTimeMillis() - start;

        // 4. 记录耗时指标与 Token 消耗
        metricsTracker.recordAiCall("lc4j-chat", costMs);
        TokenUsage usage = result.tokenUsage();
        if (usage != null) {
            log.info("[LC4J_CHAT] cost={}ms inputTokens={} outputTokens={} totalTokens={}",
                    costMs, usage.inputTokenCount(), usage.outputTokenCount(), usage.totalTokenCount());
        } else {
            log.info("[LC4J_CHAT] cost={}ms (no token usage returned)", costMs);
        }

        return result.content();
    }

    public ChatSessionResponse chatInSession(String conversationId, String question) {
        promptSecurityGuard.assertSafeUserInput(question);
        String cid = (conversationId == null || conversationId.isBlank())
                ? UUID.randomUUID().toString().replace("-", "")
                : conversationId.trim();

        String userPrompt = properties.getUserTemplate().replace("{question}", question);
        long start = System.currentTimeMillis();
        Result<String> result;
        RLock lock = redissonClient.getLock("lc4j:lock:chat:" + cid);
        boolean locked = false;
        try {
            // 等待 3 秒；-1 表示启用 Redisson Watchdog 自动续期
            locked = lock.tryLock(3, -1, TimeUnit.SECONDS);
            if (!locked) {
                throw new IllegalStateException("当前会话正在处理中，请稍后再试");
            }
            result = chatAssistant.chatInSession(cid, userPrompt);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("获取会话锁被中断", e);
        } finally {
            if (locked && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }

        long costMs = System.currentTimeMillis() - start;
        metricsTracker.recordAiCall("lc4j-session", costMs);
        log.info("[LC4J_SESSION] conversationId={} cost={}ms", cid, costMs);
        return new ChatSessionResponse(cid, question, result.content());
    }

    public PersonInfo extractPerson(String text) {
        promptSecurityGuard.assertSafeUserInput(text);
        long start = System.currentTimeMillis();
        PersonInfo info = chatAssistant.extractPerson(text);
        long costMs = System.currentTimeMillis() - start;
        metricsTracker.recordAiCall("lc4j-extract", costMs);
        log.info("[LC4J_EXTRACT] person cost={}ms result={}", costMs, info);
        return info;
    }

    public List<PersonInfo> extractPersons(String text) {
        promptSecurityGuard.assertSafeUserInput(text);
        long start = System.currentTimeMillis();
        Lc4jChatAssistant.PersonList wrapper = chatAssistant.extractPersons(text);
        List<PersonInfo> list = (wrapper == null || wrapper.persons() == null) ? List.of() : wrapper.persons();
        long costMs = System.currentTimeMillis() - start;
        metricsTracker.recordAiCall("lc4j-extract-list", costMs);
        log.info("[LC4J_EXTRACT] persons cost={}ms count={}", costMs, list.size());
        return list;
    }

    public String chatWithTools(String question) {
        promptSecurityGuard.assertSafeUserInput(question);
        long start = System.currentTimeMillis();
        Result<String> result = chatAssistant.chatWithTools(question);
        long costMs = System.currentTimeMillis() - start;
        metricsTracker.recordAiCall("lc4j-tools", costMs);
        log.info("[LC4J_TOOLS] cost={}ms", costMs);
        return result.content();
    }

    public ChatSessionResponse chatWithAdvisors(String conversationId, String question) {
        log.info("[LC4J_ADVISOR_TRACE] 0. 进入 Service 安全校验与会话记忆");
        return chatInSession(conversationId, question);
    }

    private String validateConversationId(String conversationId) {
        if (conversationId == null || !CONVERSATION_ID_PATTERN.matcher(conversationId).matches()) {
            throw new IllegalArgumentException("conversationId 只能包含字母、数字、下划线和连字符，长度 1-64");
        }
        return conversationId;
    }


    /**
     * 查询会话历史（仅 user / assistant）
     */
    public List<ChatMessage> history(String conversationId) {
        String cid = validateConversationId(conversationId);
        return lc4jChatMemoryStore.getMessages(cid).stream()
                .filter(m -> m instanceof UserMessage || m instanceof AiMessage)
                .map(m -> {
                    if (m instanceof UserMessage u) {
                        return new ChatMessage("user", u.singleText());
                    }
                    AiMessage ai = (AiMessage) m;
                    return new ChatMessage("assistant", ai.text() == null ? "" : ai.text());
                })
                .toList();
    }

    /**
     * 清空会话记忆
     */
    public void clear(String conversationId) {
        lc4jChatMemoryStore.deleteMessages(validateConversationId(conversationId));
    }

}
