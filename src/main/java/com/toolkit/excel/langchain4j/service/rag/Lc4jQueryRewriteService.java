package com.toolkit.excel.langchain4j.service.rag;

import com.toolkit.excel.langchain4j.config.Lc4jRagProperties;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 查询改写服务：只负责把用户口语化/指代化的问题改写成适合向量检索的短查询。
 * <p>
 * 约定：
 * 1. 检索链路使用改写后的 retrievalQuery；
 * 2. 最终生成回答仍然使用用户原问题 originalQuestion；
 * 3. 改写关闭、结果为空、调用异常时自动回退原问题，不能阻断检索主链路；
 * 4. 该步骤只负责产生检索句，不回答用户问题。
 */
@Service
public class Lc4jQueryRewriteService {

    private static final Logger log = LoggerFactory.getLogger(Lc4jQueryRewriteService.class);

    private static final int MAX_REWRITE_LENGTH = 300;

    private static final String REWRITE_SYSTEM_PROMPT = """
            你是知识库检索查询改写器。
            任务：把用户问题改写成适合向量检索的短查询。
            规则：
            1. 只输出改写后的查询句，不要回答问题，不要解释；
            2. 如果提供了最近对话，只用于消解指代和省略，不要从历史对话编造当前问题中不存在的信息；
            3. 输出必须能脱离历史对话独立用于检索；
            4. 保留关键实体、技术名词、版本号和数字；
            5. 去掉口语化表达、客套话和无关修饰；
            6. 不要编造用户问题中不存在的条件；
            7. 长度不超过 100 字。
            """;

    private final ChatLanguageModel chatModel;
    private final Lc4jRagProperties properties;

    public Lc4jQueryRewriteService(
            @Qualifier("lc4jChatModel") ChatLanguageModel chatModel,
            Lc4jRagProperties properties) {
        this.chatModel = chatModel;
        this.properties = properties;
    }

    /**
     * 单轮改写入口：无历史对话时保持原有行为。
     */
    public String rewrite(String question) {
        return rewrite(question, List.of());
    }

    /**
     * 多轮改写入口：把最近对话和当前问题一起交给模型，生成可独立检索的 retrievalQuery。
     * 任何异常都降级返回原问题。
     */
    public String rewrite(String question, List<ChatMessage> history) {
        int historyMessages = history == null ? 0 : history.size();
        if (!properties.isQueryRewriteEnabled()) {
            log.debug("[LC4J_QUERY_REWRITE] disabled question={} historyMessages={}",
                    abbreviate(question, 120), historyMessages);
            return question;
        }

        long start = System.currentTimeMillis();
        String historyPrompt = Lc4jRagMemoryService.formatHistory(history);
        log.info("[LC4J_QUERY_REWRITE] start originalQuestion={} historyMessages={}",
                abbreviate(question, 120), historyMessages);
        try {
            // 注意：Prompt 明确要求只输出检索查询，不回答用户问题
            String prompt = historyPrompt.isBlank()
                    ? "用户问题：\n" + question
                    : "最近对话（仅用于理解指代，不要当作事实依据）：\n" + historyPrompt
                    + "\n\n用户问题：\n" + question;
            ChatResponse response = chatModel.chat(List.of(
                    SystemMessage.from(REWRITE_SYSTEM_PROMPT),
                    UserMessage.from(prompt)
            ));
            String rewritten = normalize(response.aiMessage().text());
            if (rewritten.isBlank()) {
                log.warn("[LC4J_QUERY_REWRITE] empty result, fallback original question={} historyMessages={} cost={}ms",
                        abbreviate(question, 120), historyMessages, System.currentTimeMillis() - start);
                return question;
            }
            log.info("[LC4J_QUERY_REWRITE] done originalQuestion={} retrievalQuery={} historyMessages={} cost={}ms",
                    abbreviate(question, 120), abbreviate(rewritten, 120), historyMessages,
                    System.currentTimeMillis() - start);
            return rewritten;
        } catch (RuntimeException e) {
            // 改写属于可选增强，失败不能阻断 RAG 查询主链路
            log.warn("[LC4J_QUERY_REWRITE] failed, fallback original question={} historyMessages={} cost={}ms error={}",
                    abbreviate(question, 120), historyMessages, System.currentTimeMillis() - start, e.getMessage());
            return question;
        }
    }

    private String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.replace("\r", "\n").trim();
        // 去掉模型可能输出的代码围栏
        text = text.replace("```", "").trim();
        // 去掉常见前缀，例如“改写后的查询：”
        text = text.replaceAll("(?i)^(改写后的查询|改写后|检索查询|查询语句|query)\\s*[:：]\\s*", "");
        // 压缩换行和多余空白
        text = text.replaceAll("\\s+", " ").trim();
        // 去掉整句被引号包裹的情况
        if (text.length() >= 2) {
            char first = text.charAt(0);
            char last = text.charAt(text.length() - 1);
            if ((first == '"' && last == '"')
                    || (first == '\'' && last == '\'')
                    || (first == '“' && last == '”')
                    || (first == '‘' && last == '’')) {
                text = text.substring(1, text.length() - 1).trim();
            }
        }
        if (text.length() > MAX_REWRITE_LENGTH) {
            text = text.substring(0, MAX_REWRITE_LENGTH).trim();
        }
        return text;
    }

    private String abbreviate(String text, int maxLen) {
        if (text == null) {
            return "";
        }
        String oneLine = text.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= maxLen ? oneLine : oneLine.substring(0, maxLen) + "...";
    }
}
