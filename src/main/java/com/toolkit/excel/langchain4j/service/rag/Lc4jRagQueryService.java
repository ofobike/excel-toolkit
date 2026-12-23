package com.toolkit.excel.langchain4j.service.rag;


import com.toolkit.excel.langchain4j.config.Lc4jRagProperties;
import com.toolkit.excel.langchain4j.dto.response.Lc4jRagQueryResponse;
import com.toolkit.excel.langchain4j.dto.response.Lc4jRagSource;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import dev.langchain4j.store.embedding.EmbeddingStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.regex.Pattern;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;

@Service
public class Lc4jRagQueryService {

    private static final Logger log = LoggerFactory.getLogger(Lc4jRagQueryService.class);

    private static final String SYSTEM_PROMPT = """
            你是严谨的知识库助手，只能依据给定的参考资料回答问题。
            要求：
            1. 不要编造参考资料之外的内容；
            2. 回答末尾标注来源标题；
            3. 参考资料中没有答案时，直接回答“知识库中没有找到相关内容”。
            """;

    /** 版本号白名单：和入库保持一致，防止非法字符进入 metadata filter */
    private static final Pattern VERSION_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");
    private static final int MAX_QUESTION_LENGTH = 4000;
    private static final String NO_RESULT_ANSWER = "知识库中没有找到相关内容，请先上传文档或换个问法。";

    private final EmbeddingModel embeddingModel;
    private final EmbeddingStore<TextSegment> embeddingStore;
    private final ChatLanguageModel chatModel;
    private final Lc4jRagProperties properties;
    private final Lc4jQueryRewriteService queryRewriteService;
    private final Lc4jRerankService rerankService;

    public Lc4jRagQueryService(
            @Qualifier("lc4jEmbeddingModel") EmbeddingModel embeddingModel,
            @Qualifier("lc4jEmbeddingStore") EmbeddingStore<TextSegment> embeddingStore,
            @Qualifier("lc4jChatModel") ChatLanguageModel chatModel,
            Lc4jRagProperties properties,
            Lc4jQueryRewriteService queryRewriteService,
            Lc4jRerankService rerankService) {
        this.embeddingModel = embeddingModel;
        this.embeddingStore = embeddingStore;
        this.chatModel = chatModel;
        this.properties = properties;
        this.queryRewriteService = queryRewriteService;
        this.rerankService = rerankService;
    }

    public Lc4jRagQueryResponse query(String question, String version, Integer topK, Double minScore) {
        validateQuestion(question);
        String safeVersion = normalizeVersion(version);
        int finalTopK = resolveTopK(topK);
        double finalMinScore = resolveMinScore(minScore);
        long totalStart = System.currentTimeMillis();

        try {
            // 0. 查询改写：检索使用改写句，最终生成使用用户原问题
            //    改写关闭/失败/为空时 queryRewriteService 自动返回原问题
            String originalQuestion = question;
            String retrievalQuery = queryRewriteService.rewrite(originalQuestion);

            // 第一道闸粗筛数量：开启 rerank 时多召回候选，否则仍按最终 topK 查询
            boolean rerankEnabled = properties.isRerankEnabled();
            int candidateK = rerankEnabled
                    ? Math.max(finalTopK, Math.min(100, properties.getCandidateTopK()))
                    : finalTopK;

            log.info("[LC4J_RAG_QUERY] 开始查询 原始问题={} 检索查询={} 版本={} 版本过滤={} topK={} minScore={} 粗筛候选数={} rerank={}",
                    abbreviateLog(originalQuestion, 120), abbreviateLog(retrievalQuery, 120), safeVersion,
                    safeVersion == null ? "ALL_VERSIONS" : "EXACT", finalTopK, finalMinScore, candidateK, rerankEnabled);

            // 1. 问题向量化：只对检索 query 做 embedding
            long embedStart = System.currentTimeMillis();
            Embedding queryEmbedding = embeddingModel.embed(retrievalQuery).content();
            long embedCost = System.currentTimeMillis() - embedStart;

            // 2. 第一道闸：向量相似度粗筛；指定 version 时在向量检索层就做 metadata 过滤
            EmbeddingSearchRequest.EmbeddingSearchRequestBuilder requestBuilder = EmbeddingSearchRequest.builder()
                    .queryEmbedding(queryEmbedding)
                    .maxResults(candidateK)
                    .minScore(finalMinScore);

            if (safeVersion != null) {
                requestBuilder.filter(metadataKey("version").isEqualTo(safeVersion));
            }

            long searchStart = System.currentTimeMillis();
            EmbeddingSearchResult<TextSegment> searchResult = embeddingStore.search(requestBuilder.build());
            long searchCost = System.currentTimeMillis() - searchStart;
            List<EmbeddingMatch<TextSegment>> matches = new ArrayList<>(searchResult.matches());

            // 防御性二次过滤：即使底层 VectorStore 未正确执行 filter，也绝不放行其它版本
            if (safeVersion != null) {
                int before = matches.size();
                matches.removeIf(m -> m == null
                        || m.embedded() == null
                        || !safeVersion.equals(m.embedded().metadata().getString("version")));
                if (matches.size() != before) {
                    log.warn("[LC4J_RAG_QUERY] 版本二次过滤 版本={} 丢弃={}",
                            safeVersion, before - matches.size());
                }
            }

            // 粗筛后去重，避免同一片段重复进入精排和上下文
            matches = deduplicateMatches(matches);

            log.info("[LC4J_RAG_QUERY] 粗筛完成 原始问题={} 检索查询={} 版本={} 版本过滤={} 向量化耗时={}ms 检索耗时={}ms 粗筛候选={} 向量分={}",
                    abbreviateLog(originalQuestion, 60), abbreviateLog(retrievalQuery, 60), safeVersion,
                    safeVersion == null ? "ALL_VERSIONS" : "EXACT", embedCost, searchCost, matches.size(),
                    matches.stream()
                            .map(m -> String.format("%.4f", m.score()))
                            .collect(Collectors.joining(",")));

            // 3. 无命中直接兜底
            if (matches.isEmpty()) {
                log.warn("[LC4J_RAG_QUERY] 无命中 原始问题={} 检索查询={} 版本={} 版本过滤={} topK={} minScore={} 总耗时={}ms",
                        abbreviateLog(originalQuestion, 120), abbreviateLog(retrievalQuery, 120), safeVersion,
                        safeVersion == null ? "ALL_VERSIONS" : "EXACT", finalTopK, finalMinScore,
                        System.currentTimeMillis() - totalStart);
                return new Lc4jRagQueryResponse(question, NO_RESULT_ANSWER, List.of());
            }

            // 4. 第二道闸：rerank 精排；关闭 rerank 时服务内部按向量分截断
            List<Lc4jRerankService.RankedSegment> ranked = rerankService.rerank(retrievalQuery, matches, finalTopK);
            if (ranked.isEmpty()) {
                // 理论上 rerankService 已兜底；这里再保一层，保证主链路不因精排空结果中断
                log.warn("[LC4J_RAG_QUERY] 精排结果为空，使用粗筛前{}条兜底", finalTopK);
                ranked = matches.stream()
                        .limit(finalTopK)
                        .map(m -> new Lc4jRerankService.RankedSegment(m, m.score(), m.score(), "vector"))
                        .toList();
            }
            log.info("[LC4J_RAG_QUERY] 精排接入完成 粗筛候选={} 最终片段={} rerank={}",
                    matches.size(), ranked.size(), rerankEnabled);

            // 5. 拼上下文：使用精排后的最终片段，带来源标识并按最大上下文字符数截断
            String context = buildContext(ranked);
            if (context.isBlank()) {
                return new Lc4jRagQueryResponse(question, NO_RESULT_ANSWER, List.of());
            }
            // 注意：生成回答时使用用户原问题，不能用改写句替代
            String userPrompt = """
                    参考资料：
                    %s

                    问题：%s
                    """.formatted(context, originalQuestion);

            // 6. 调用模型（LangChain4j 1.0.0-beta3 使用 chat(List<ChatMessage>)）
            long chatStart = System.currentTimeMillis();
            ChatResponse chatResponse = chatModel.chat(List.of(
                    SystemMessage.from(SYSTEM_PROMPT),
                    UserMessage.from(userPrompt)
            ));
            long chatCost = System.currentTimeMillis() - chatStart;
            String answer = chatResponse.aiMessage().text();

            // 7. 组装 sources：score 为最终排序分（开启 rerank 时为精排分）
            int snippetLength = Math.max(1, properties.getSnippetLength());
            List<Lc4jRagSource> sources = ranked.stream().map(r -> {
                TextSegment segment = r.match().embedded();
                return new Lc4jRagSource(
                        segment.metadata().getString("title"),
                        segment.metadata().getString("version"),
                        parseChunkIndex(segment.metadata().getString("chunkIndex")),
                        r.rerankScore(),
                        snippet(segment.text(), snippetLength)
                );
            }).toList();

            log.info("[LC4J_RAG_QUERY] 查询完成 原始问题={} 检索查询={} 版本={} 版本过滤={} 最终片段={} 生成耗时={}ms 总耗时={}ms 回答长度={}",
                    abbreviateLog(originalQuestion, 60), abbreviateLog(retrievalQuery, 60), safeVersion,
                    safeVersion == null ? "ALL_VERSIONS" : "EXACT", sources.size(), chatCost,
                    System.currentTimeMillis() - totalStart, answer == null ? 0 : answer.length());
            // 返回给前端的 question 仍是用户原问题
            return new Lc4jRagQueryResponse(originalQuestion, answer, sources);
        } catch (RuntimeException e) {
            log.error("[LC4J_RAG_QUERY] 查询失败 原始问题={} 版本={} 总耗时={}ms 错误={}",
                    abbreviateLog(question, 120), safeVersion,
                    System.currentTimeMillis() - totalStart, e.getMessage(), e);
            throw e;
        }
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
            log.warn("[LC4J_RAG_QUERY] topK 超过上限 requested={} max={} 使用上限值", resolved, maxTopK);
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

    private List<EmbeddingMatch<TextSegment>> deduplicateMatches(List<EmbeddingMatch<TextSegment>> matches) {
        Map<String, EmbeddingMatch<TextSegment>> distinct = new LinkedHashMap<>();
        for (EmbeddingMatch<TextSegment> match : matches) {
            if (match == null || match.embedded() == null) {
                continue;
            }
            String text = match.embedded().text();
            if (text == null || text.isBlank()) {
                continue;
            }
            distinct.putIfAbsent(text, match);
        }
        return new ArrayList<>(distinct.values());
    }

    private String buildContext(List<Lc4jRerankService.RankedSegment> ranked) {
        int maxChars = Math.max(1, properties.getMaxContextChars());
        StringBuilder context = new StringBuilder();
        for (Lc4jRerankService.RankedSegment item : ranked) {
            if (item == null || item.match() == null || item.match().embedded() == null) {
                continue;
            }
            TextSegment segment = item.match().embedded();
            String text = segment.text();
            if (text == null || text.isBlank()) {
                continue;
            }
            String title = segment.metadata().getString("title");
            String version = segment.metadata().getString("version");
            String block = "【来源: " + (title == null ? "未命名文档" : title)
                    + (version == null ? "" : " / " + version) + "】\n" + text + "\n\n";
            if (context.length() + block.length() > maxChars) {
                if (context.length() == 0) {
                    context.append(block, 0, Math.min(block.length(), maxChars));
                }
                break;
            }
            context.append(block);
        }
        return context.toString();
    }

    private String abbreviateLog(String text, int maxLen) {
        if (text == null) return "";
        return text.length() <= maxLen ? text : text.substring(0, maxLen) + "...";
    }

    private Integer parseChunkIndex(String value) {
        try {
            return value == null ? null : Integer.valueOf(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String snippet(String text, int maxLen) {
        if (text == null) return "";
        return text.length() <= maxLen ? text : text.substring(0, maxLen) + "...";
    }
}
