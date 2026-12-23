package com.toolkit.excel.langchain4j.service.rag;

import com.toolkit.excel.langchain4j.config.Lc4jRagProperties;
import com.toolkit.excel.langchain4j.dto.response.Lc4jRagQueryResponse;
import com.toolkit.excel.langchain4j.dto.response.Lc4jRagSource;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.query.Query;
import dev.langchain4j.service.AiServices;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * LangChain4j 声明式 RAG 查询服务（与手工 RAG 并列，不改变原有 /api/lc4j/rag/query 逻辑）。
 *
 * <p>职责差异：
 * 1. 手工 RAG：Lc4jRagQueryService 自己检索、拼上下文、调用 chatModel；
 * 2. 声明式 RAG：通过 AiServices + ContentRetriever，把“检索 + 内容注入 + Chat 调用”
 *    交给 LangChain4j 框架完成。</p>
 *
 * <p>检索逻辑本身不改变：复用现有版本隔离、查询改写、向量粗筛、二次过滤、
 * rerank 双闸、最大上下文字符数限制；只是接入方式从手工拼 Prompt 换成声明式 AiServices。</p>
 */
@Service
public class Lc4jDeclarativeRagService {

    private static final Logger log = LoggerFactory.getLogger(Lc4jDeclarativeRagService.class);

    private static final Pattern VERSION_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");
    private static final int MAX_QUESTION_LENGTH = 4000;
    private static final String NO_RESULT_ANSWER = "知识库中没有找到相关内容，请先上传文档或换个问法。";

    private final EmbeddingModel embeddingModel;
    private final ChatLanguageModel chatModel;
    private final Lc4jRagProperties properties;
    private final Lc4jQueryRewriteService queryRewriteService;
    private final Lc4jRerankService rerankService;
    private final Lc4jHybridSearchService hybridSearchService;
    private final Lc4jRagMemoryService ragMemoryService;
    private final RedissonClient redissonClient;

    public Lc4jDeclarativeRagService(
            @Qualifier("lc4jEmbeddingModel") EmbeddingModel embeddingModel,
            @Qualifier("lc4jChatModel") ChatLanguageModel chatModel,
            Lc4jRagProperties properties,
            Lc4jQueryRewriteService queryRewriteService,
            Lc4jRerankService rerankService,
            Lc4jHybridSearchService hybridSearchService,
            Lc4jRagMemoryService ragMemoryService,
            RedissonClient redissonClient) {
        this.embeddingModel = embeddingModel;
        this.chatModel = chatModel;
        this.properties = properties;
        this.queryRewriteService = queryRewriteService;
        this.rerankService = rerankService;
        this.hybridSearchService = hybridSearchService;
        this.ragMemoryService = ragMemoryService;
        this.redissonClient = redissonClient;
    }

    public Lc4jRagQueryResponse query(String question, String version, Integer topK, Double minScore) {
        return query(question, version, topK, minScore, null);
    }

    public Lc4jRagQueryResponse query(String question, String version, Integer topK, Double minScore,
                                      String conversationId) {
        validateQuestion(question);
        String safeVersion = normalizeVersion(version);
        int finalTopK = resolveTopK(topK);
        double finalMinScore = resolveMinScore(minScore);
        String cid = ragMemoryService.normalizeConversationId(conversationId);
        if (cid == null) {
            return queryInternal(question, safeVersion, finalTopK, finalMinScore, null, List.of());
        }

        RLock lock = redissonClient.getLock("lc4j:lock:chat:" + cid);
        boolean locked = false;
        try {
            locked = lock.tryLock(3, -1, TimeUnit.SECONDS);
            if (!locked) {
                throw new IllegalStateException("当前会话正在处理中，请稍后再试");
            }
            List<ChatMessage> history = ragMemoryService.loadHistory(cid);
            return queryInternal(question, safeVersion, finalTopK, finalMinScore, cid, history);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("获取会话锁被中断", e);
        } finally {
            if (locked && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    private Lc4jRagQueryResponse queryInternal(String question, String safeVersion, int finalTopK,
                                                double finalMinScore, String conversationId,
                                                List<ChatMessage> history) {
        long totalStart = System.currentTimeMillis();
        String originalQuestion = question;
        // 多轮声明式 RAG：把历史拼到用户消息中，供改写器和生成模型理解指代；
        // 明确标注历史不作为事实依据，最终事实仍来自检索上下文。
        String questionWithHistory = ragMemoryService.buildQuestionWithHistory(originalQuestion, history);
        try {
            log.info("[LC4J_RAG_DECLARATIVE] 开始声明式问答 会话={} 历史消息数={} 原始问题={} 版本={} 版本过滤={} topK={} minScore={}",
                    conversationId == null ? "-" : conversationId, history.size(),
                    abbreviate(originalQuestion, 120), safeVersion,
                    safeVersion == null ? "ALL_VERSIONS" : "EXACT", finalTopK, finalMinScore);

            // 1. 创建本次请求专属的 ContentRetriever。
            //    version/topK/minScore 是请求级参数，不能做成全局单例 Retriever 的固定 filter，
            //    否则不同请求的版本过滤会互相干扰。
            Lc4jDeclarativeContentRetriever contentRetriever = new Lc4jDeclarativeContentRetriever(
                    embeddingModel,
                    properties,
                    queryRewriteService,
                    rerankService,
                    hybridSearchService,
                    safeVersion,
                    finalTopK,
                    finalMinScore);

            // 2. 先执行一次检索：保持与手工 RAG 相同语义，无命中时直接返回兜底，不调用模型。
            //    同一个 retriever 在随后 AiServices 调用时会复用本次结果缓存，不会重复检索。
            List<Content> contents = contentRetriever.retrieve(Query.from(questionWithHistory));
            if (contents.isEmpty()) {
                saveTurn(conversationId, originalQuestion, NO_RESULT_ANSWER);
                log.warn("[LC4J_RAG_DECLARATIVE] 无命中，直接兜底 会话={} 原始问题={} 版本={} 版本过滤={} 总耗时={}ms",
                        conversationId == null ? "-" : conversationId,
                        abbreviate(originalQuestion, 120), safeVersion,
                        safeVersion == null ? "ALL_VERSIONS" : "EXACT",
                        System.currentTimeMillis() - totalStart);
                return new Lc4jRagQueryResponse(question, NO_RESULT_ANSWER, List.of());
            }

            // 3. 声明式构建 AiServices 代理：
            //    - 系统提示词来自 Lc4jDeclarativeRagAssistant 上的 @SystemMessage；
            //    - 用户消息包含当前问题与最近历史，检索内容由 ContentRetriever 自动注入 Prompt。
            Lc4jDeclarativeRagAssistant assistant = AiServices.builder(Lc4jDeclarativeRagAssistant.class)
                    .chatLanguageModel(chatModel)
                    .contentRetriever(contentRetriever)
                    .build();

            long chatStart = System.currentTimeMillis();
            String answer = assistant.answer(questionWithHistory);
            long chatCost = System.currentTimeMillis() - chatStart;

            // 4. 写回 Redis 会话记忆；写入失败只告警，不影响本次响应
            saveTurn(conversationId, originalQuestion, answer);

            List<Lc4jRagSource> sources = contentRetriever.sources();
            log.info("[LC4J_RAG_DECLARATIVE] 声明式问答完成 会话={} 原始问题={} 检索查询={} 版本={} 版本过滤={} 注入内容={} 最终来源={} 生成耗时={}ms 总耗时={}ms 回答长度={}",
                    conversationId == null ? "-" : conversationId,
                    abbreviate(originalQuestion, 60), abbreviate(contentRetriever.retrievalQuery(), 60), safeVersion,
                    safeVersion == null ? "ALL_VERSIONS" : "EXACT", contents.size(), sources.size(),
                    chatCost, System.currentTimeMillis() - totalStart, answer == null ? 0 : answer.length());

            return new Lc4jRagQueryResponse(originalQuestion, answer, sources);
        } catch (RuntimeException e) {
            log.error("[LC4J_RAG_DECLARATIVE] 声明式问答失败 会话={} 历史消息数={} 原始问题={} 版本={} 总耗时={}ms 错误={}",
                    conversationId == null ? "-" : conversationId, history.size(),
                    abbreviate(originalQuestion, 120), safeVersion,
                    System.currentTimeMillis() - totalStart, e.getMessage(), e);
            throw e;
        }
    }

    private void saveTurn(String conversationId, String question, String answer) {
        if (conversationId == null) {
            return;
        }
        ragMemoryService.saveTurn(conversationId, question, answer);
    }

    private void validateQuestion(String question) {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("question 不能为空");
        }
        if (question.length() > MAX_QUESTION_LENGTH) {
            throw new IllegalArgumentException("question 长度不能超过 " + MAX_QUESTION_LENGTH);
        }
    }

    private String normalizeVersion(String version) {
        if (version == null || version.isBlank()) {
            return null;
        }
        String safeVersion = version.trim();
        if (!VERSION_PATTERN.matcher(safeVersion).matches()) {
            throw new IllegalArgumentException("version 只允许字母、数字、点、下划线、短横线，长度 1-64");
        }
        return safeVersion;
    }

    private int resolveTopK(Integer topK) {
        int defaultTopK = Math.max(1, properties.getTopK());
        int maxTopK = Math.max(defaultTopK, properties.getMaxTopK());
        int resolved = topK == null ? defaultTopK : topK;
        if (resolved <= 0) {
            throw new IllegalArgumentException("topK 必须大于 0");
        }
        if (resolved > maxTopK) {
            log.warn("[LC4J_RAG_DECLARATIVE] topK 超过上限 requested={} max={} 使用上限值", resolved, maxTopK);
            resolved = maxTopK;
        }
        return resolved;
    }

    private double resolveMinScore(Double minScore) {
        double resolved = minScore == null ? properties.getMinScore() : minScore;
        if (Double.isNaN(resolved) || resolved < 0.0 || resolved > 1.0) {
            throw new IllegalArgumentException("minScore 必须在 0~1 之间");
        }
        return resolved;
    }

    private String abbreviate(String text, int maxLen) {
        if (text == null) return "";
        String oneLine = text.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= maxLen ? oneLine : oneLine.substring(0, maxLen) + "...";
    }
}
