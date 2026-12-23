package com.toolkit.excel.langchain4j.service.rag;

import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;

/**
 * LangChain4j 声明式 RAG 助手接口。
 *
 * <p>由 {@code AiServices.builder(...).contentRetriever(...).build()} 生成动态代理：
 * 1. 调用方只声明问题和系统提示词；
 * 2. 检索、内容注入、拼 Prompt、调用模型由 LangChain4j 完成；
 * 3. 具体检索逻辑由 {@link Lc4jDeclarativeContentRetriever} 复用现有 RAG 能力。</p>
 *
 * <p>该接口独立于现有手工 RAG 查询服务，不改变原有 /api/lc4j/rag/query 逻辑。</p>
 */
public interface Lc4jDeclarativeRagAssistant {

    @SystemMessage("""
            你是严谨的知识库助手，只能依据给定的参考资料回答问题。
            要求：
            1. 不要编造参考资料之外的内容；
            2. 回答末尾标注来源标题；
            3. 参考资料中没有答案时，直接回答“知识库中没有找到相关内容”。
            """)
    String answer(@UserMessage String question);
}
