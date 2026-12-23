package com.toolkit.excel.langchain4j.service.rag;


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

import java.util.List;
import java.util.stream.Collectors;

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

    private final EmbeddingModel embeddingModel;
    private final EmbeddingStore<TextSegment> embeddingStore;
    private final ChatLanguageModel chatModel;

    public Lc4jRagQueryService(
            @Qualifier("lc4jEmbeddingModel") EmbeddingModel embeddingModel,
            @Qualifier("lc4jEmbeddingStore") EmbeddingStore<TextSegment> embeddingStore,
            @Qualifier("lc4jChatModel") ChatLanguageModel chatModel) {
        this.embeddingModel = embeddingModel;
        this.embeddingStore = embeddingStore;
        this.chatModel = chatModel;
    }
    public Lc4jRagQueryResponse query(String question, String version, Integer topK, Double minScore) {
        int finalTopK = (topK == null || topK <= 0) ? 4 : Math.min(topK, 20);
        double finalMinScore = minScore == null ? 0.4 : minScore;
        String safeVersion = (version == null || version.isBlank()) ? null : version.trim();
        long totalStart = System.currentTimeMillis();
        log.info("[LC4J_RAG_QUERY] start question={} version={} topK={} minScore={}",
                abbreviateLog(question, 120), safeVersion, finalTopK, finalMinScore);

        try {
            // 1. 问题向量化
            long embedStart = System.currentTimeMillis();
            Embedding queryEmbedding = embeddingModel.embed(question).content();
            long embedCost = System.currentTimeMillis() - embedStart;

            // 2. 相似度检索
            EmbeddingSearchRequest.EmbeddingSearchRequestBuilder requestBuilder = EmbeddingSearchRequest.builder()
                    .queryEmbedding(queryEmbedding)
                    .maxResults(finalTopK)
                    .minScore(finalMinScore);

            if (safeVersion != null) {
                requestBuilder.filter(metadataKey("version").isEqualTo(safeVersion));
            }

            long searchStart = System.currentTimeMillis();
            EmbeddingSearchResult<TextSegment> searchResult = embeddingStore.search(requestBuilder.build());
            long searchCost = System.currentTimeMillis() - searchStart;
            List<EmbeddingMatch<TextSegment>> matches = searchResult.matches();

            log.info("[LC4J_RAG_QUERY] retrieved question={} version={} embedCost={}ms searchCost={}ms matches={} topScores={}",
                    abbreviateLog(question, 60), safeVersion, embedCost, searchCost, matches.size(),
                    matches.stream()
                            .map(m -> String.format("%.4f", m.score()))
                            .collect(Collectors.joining(",")));

            // 3. 无命中直接兜底
            if (matches.isEmpty()) {
                log.warn("[LC4J_RAG_QUERY] no_match question={} version={} topK={} minScore={} totalCost={}ms",
                        abbreviateLog(question, 120), safeVersion, finalTopK, finalMinScore,
                        System.currentTimeMillis() - totalStart);
                return new Lc4jRagQueryResponse(question,
                        "知识库中没有找到相关内容，请先上传文档或换个问法。", List.of());
            }

            // 4. 拼上下文
            String context = matches.stream()
                    .map(m -> m.embedded().text())
                    .collect(Collectors.joining("\n\n"));
            String userPrompt = """
                    参考资料：
                    %s

                    问题：%s
                    """.formatted(context, question);

            // 5. 调用模型（LangChain4j 1.0.0-beta3 使用 chat(List<ChatMessage>)）
            long chatStart = System.currentTimeMillis();
            ChatResponse chatResponse = chatModel.chat(List.of(
                    SystemMessage.from(SYSTEM_PROMPT),
                    UserMessage.from(userPrompt)
            ));
            long chatCost = System.currentTimeMillis() - chatStart;
            String answer = chatResponse.aiMessage().text();

            // 6. 组装 sources
            List<Lc4jRagSource> sources = matches.stream().map(m -> {
                TextSegment segment = m.embedded();
                return new Lc4jRagSource(
                        segment.metadata().getString("title"),
                        segment.metadata().getString("version"),
                        parseChunkIndex(segment.metadata().getString("chunkIndex")),
                        m.score(),
                        snippet(segment.text(), 200)
                );
            }).toList();

            log.info("[LC4J_RAG_QUERY] done question={} version={} matches={} chatCost={}ms totalCost={}ms answerLength={}",
                    abbreviateLog(question, 60), safeVersion, sources.size(), chatCost,
                    System.currentTimeMillis() - totalStart, answer == null ? 0 : answer.length());
            return new Lc4jRagQueryResponse(question, answer, sources);
        } catch (RuntimeException e) {
            log.error("[LC4J_RAG_QUERY] failed question={} version={} totalCost={}ms error={}",
                    abbreviateLog(question, 120), safeVersion,
                    System.currentTimeMillis() - totalStart, e.getMessage(), e);
            throw e;
        }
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
