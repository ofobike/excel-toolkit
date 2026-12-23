package com.toolkit.excel.langchain4j.service.rag;

import com.toolkit.excel.langchain4j.config.Lc4jRagProperties;
import com.toolkit.excel.langchain4j.dto.response.Lc4jRagSource;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.ContentMetadata;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * LangChain4j 声明式 RAG 的自定义 ContentRetriever。
 *
 * <p>为什么不直接用 {@code EmbeddingStoreContentRetriever}：
 * 当前项目的检索链路除了向量检索，还需要复用的既有逻辑包括：
 * 1. 版本白名单与 metadata 版本过滤、结果二次过滤；
 * 2. 查询改写（检索用改写句，生成用原问题）；
 * 3. 第一道闸粗筛 + 第二道闸 rerank；
 * 4. 去重、最大上下文字符数限制。</p>
 *
 * <p>因此通过实现 ContentRetriever SPI 接入 AiServices，既保留现有检索行为，
 * 又由 LangChain4j 负责内容注入和模型调用，形成声明式 RAG 对照实现。</p>
 *
 * <p>同一个实例在一次请求内可能被调用两次（一次用于无命中预检查，一次由 AiServices 调用），
 * 这里按 query 文本缓存本次检索结果，避免重复 embedding 和 rerank。</p>
 */
public class Lc4jDeclarativeContentRetriever implements ContentRetriever {

    private static final Logger log = LoggerFactory.getLogger(Lc4jDeclarativeContentRetriever.class);

    private final EmbeddingModel embeddingModel;
    private final Lc4jRagProperties properties;
    private final Lc4jQueryRewriteService queryRewriteService;
    private final Lc4jRerankService rerankService;
    private final Lc4jHybridSearchService hybridSearchService;

    /** 本次请求指定的版本；null 表示不按版本过滤，保留全版本检索语义 */
    private final String safeVersion;
    private final int finalTopK;
    private final double finalMinScore;

    /** 缓存本次查询结果，避免同一次 AiServices 调用重复检索 */
    private volatile String cachedQuestion;
    private volatile RetrievalState cachedState;

    public Lc4jDeclarativeContentRetriever(
            EmbeddingModel embeddingModel,
            Lc4jRagProperties properties,
            Lc4jQueryRewriteService queryRewriteService,
            Lc4jRerankService rerankService,
            Lc4jHybridSearchService hybridSearchService,
            String safeVersion,
            int finalTopK,
            double finalMinScore) {
        this.embeddingModel = embeddingModel;
        this.properties = properties;
        this.queryRewriteService = queryRewriteService;
        this.rerankService = rerankService;
        this.hybridSearchService = hybridSearchService;
        this.safeVersion = safeVersion;
        this.finalTopK = finalTopK;
        this.finalMinScore = finalMinScore;
    }

    @Override
    public List<Content> retrieve(Query query) {
        String question = query == null ? "" : query.text();
        if (cachedState != null && Objects.equals(cachedQuestion, question)) {
            log.debug("[LC4J_RAG_DECLARATIVE] 使用本次请求缓存的检索结果 question={}", abbreviate(question, 100));
            return cachedState.contents();
        }

        RetrievalState state = retrieveInternal(question);
        cachedQuestion = question;
        cachedState = state;
        return state.contents();
    }

    /**
     * 返回最后一次检索得到的 sources，供接口响应使用。
     * 必须在 retrieve 之后调用；如果尚未检索则返回空列表。
     */
    public List<Lc4jRagSource> sources() {
        RetrievalState state = cachedState;
        if (state == null) {
            return List.of();
        }
        int snippetLength = Math.max(1, properties.getSnippetLength());
        return state.ranked().stream().map(item -> {
            TextSegment segment = item.match().embedded();
            return new Lc4jRagSource(
                    segment.metadata().getString("title"),
                    segment.metadata().getString("version"),
                    parseChunkIndex(segment.metadata().getString("chunkIndex")),
                    item.rerankScore(),
                    snippet(segment.text(), snippetLength)
            );
        }).toList();
    }

    public String retrievalQuery() {
        RetrievalState state = cachedState;
        return state == null ? null : state.retrievalQuery();
    }

    private RetrievalState retrieveInternal(String originalQuestion) {
        long totalStart = System.currentTimeMillis();

        // 0. 查询改写：与手工 RAG 保持一致，检索用改写句，生成用原问题
        String retrievalQuery = queryRewriteService.rewrite(originalQuestion);

        // 第一道闸粗筛数量：开启 rerank 时多召回候选，否则按最终 topK 查询
        boolean rerankEnabled = properties.isRerankEnabled();
        int candidateK = rerankEnabled
                ? Math.max(finalTopK, Math.min(100, properties.getCandidateTopK()))
                : finalTopK;

        log.info("[LC4J_RAG_DECLARATIVE] 开始声明式检索 原始问题={} 检索查询={} 版本={} 版本过滤={} topK={} minScore={} 粗筛候选数={} rerank={}",
                abbreviate(originalQuestion, 120), abbreviate(retrievalQuery, 120), safeVersion,
                safeVersion == null ? "ALL_VERSIONS" : "EXACT", finalTopK, finalMinScore, candidateK, rerankEnabled);

        // 1. 问题向量化：与手工 RAG 一致，只对检索 query 做 embedding
        long embedStart = System.currentTimeMillis();
        Embedding queryEmbedding = embeddingModel.embed(retrievalQuery).content();
        long embedCost = System.currentTimeMillis() - embedStart;

        // 2. 第一道闸：混合粗筛（pgvector 向量 + PostgreSQL 关键词）；
        //    版本 filter、二次过滤、去重、融合都在 hybridSearchService 内完成
        long searchStart = System.currentTimeMillis();
        Lc4jHybridSearchService.HybridSearchResult hybridResult = hybridSearchService.search(
                retrievalQuery, queryEmbedding, safeVersion, candidateK, finalMinScore);
        long searchCost = System.currentTimeMillis() - searchStart;
        List<EmbeddingMatch<TextSegment>> matches = new ArrayList<>(hybridResult.candidates());

        log.info("[LC4J_RAG_DECLARATIVE] 粗筛完成 原始问题={} 检索查询={} 版本={} 版本过滤={} 向量化耗时={}ms 检索耗时={}ms 向量命中={} 关键词命中={} 粗筛候选={} 融合分={}",
                abbreviate(originalQuestion, 60), abbreviate(retrievalQuery, 60), safeVersion,
                safeVersion == null ? "ALL_VERSIONS" : "EXACT", embedCost, searchCost,
                hybridResult.vectorHits(), hybridResult.keywordHits(), matches.size(),
                matches.stream().map(match -> String.format("%.4f", match.score())).toList());

        if (matches.isEmpty()) {
            log.warn("[LC4J_RAG_DECLARATIVE] 无命中 原始问题={} 检索查询={} 版本={} 版本过滤={} topK={} minScore={} 总耗时={}ms",
                    abbreviate(originalQuestion, 120), abbreviate(retrievalQuery, 120), safeVersion,
                    safeVersion == null ? "ALL_VERSIONS" : "EXACT", finalTopK, finalMinScore,
                    System.currentTimeMillis() - totalStart);
            return new RetrievalState(originalQuestion, retrievalQuery, List.of(), List.of());
        }

        // 3. 第二道闸：rerank 精排；关闭 rerank 时内部按向量分截断
        List<Lc4jRerankService.RankedSegment> ranked = rerankService.rerank(retrievalQuery, matches, finalTopK);
        if (ranked.isEmpty()) {
            log.warn("[LC4J_RAG_DECLARATIVE] 精排结果为空，使用粗筛前{}条兜底", finalTopK);
            ranked = matches.stream()
                    .limit(finalTopK)
                    .map(match -> new Lc4jRerankService.RankedSegment(match, match.score(), match.score(), "vector"))
                    .toList();
        }
        log.info("[LC4J_RAG_DECLARATIVE] 精排接入完成 粗筛候选={} 最终片段={} rerank={}",
                matches.size(), ranked.size(), rerankEnabled);

        // 4. 转成 LangChain4j Content：保留来源元数据、向量分、精排分；
        //    同时按 maxContextChars 截断，与手工 RAG 的上下文窗口保持一致
        List<Content> contents = buildContents(ranked);
        log.info("[LC4J_RAG_DECLARATIVE] 检索完成 原始问题={} 检索查询={} 最终片段={} 注入内容数={} 总耗时={}ms",
                abbreviate(originalQuestion, 60), abbreviate(retrievalQuery, 60), ranked.size(),
                contents.size(), System.currentTimeMillis() - totalStart);
        return new RetrievalState(originalQuestion, retrievalQuery, ranked, contents);
    }

    private List<Content> buildContents(List<Lc4jRerankService.RankedSegment> ranked) {
        int maxChars = Math.max(1, properties.getMaxContextChars());
        int used = 0;
        List<Content> contents = new ArrayList<>();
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
            String header = "【来源: " + (title == null ? "未命名文档" : title)
                    + (version == null ? "" : " / " + version) + "】\n";
            String block = header + text;
            int remaining = maxChars - used;
            if (remaining <= 0) {
                break;
            }
            if (block.length() > remaining) {
                if (used == 0) {
                    block = block.substring(0, Math.min(block.length(), remaining));
                } else {
                    break;
                }
            }

            // 保留原始 metadata（title/version/chunkIndex），方便后续扩展引用展示
            Metadata metadata = segment.metadata().copy();
            TextSegment outSegment = TextSegment.from(block, metadata);
            Map<ContentMetadata, Object> contentMetadata = new LinkedHashMap<>();
            contentMetadata.put(ContentMetadata.SCORE, item.vectorScore());
            contentMetadata.put(ContentMetadata.RERANKED_SCORE, item.rerankScore());
            contents.add(Content.from(outSegment, contentMetadata));
            used += block.length();
        }
        return contents;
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

    private String abbreviate(String text, int maxLen) {
        if (text == null) return "";
        String oneLine = text.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= maxLen ? oneLine : oneLine.substring(0, maxLen) + "...";
    }

    private record RetrievalState(
            String originalQuestion,
            String retrievalQuery,
            List<Lc4jRerankService.RankedSegment> ranked,
            List<Content> contents
    ) {
    }
}
