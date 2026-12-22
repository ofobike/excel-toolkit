package com.toolkit.excel.langchain4j.service.chat;

import com.toolkit.excel.ai.entity.PersonInfo;
import dev.langchain4j.service.*;

import java.util.List;

/**
 * LangChain4j 声明式 AI 服务接口：
 * 由 Lc4jConfig 通过 AiServices.builder(...) 生成动态代理实现，与 Spring AI 完全隔离。
 */
public interface Lc4jChatAssistant {

    @SystemMessage("你是一个简洁、专业的中文 AI 助手，回答控制在 150 字以内。")
    Result<String> chat(@UserMessage String question);

    TokenStream streamChat(@UserMessage String question);

    Result<String> chatInSession(@MemoryId String conversionId,@UserMessage String question);

    @SystemMessage("你是信息抽取助手，只根据用户提供的文本抽取信息。无法判断的字段返回 null，不要编造。")
    PersonInfo extractPerson(@UserMessage String text);

    record PersonList(List<PersonInfo> persons) {
    }

    @SystemMessage("你是信息抽取助手，请从文本中抽取所有人物信息。无法判断的字段返回 null，不要编造。")
    PersonList extractPersons(@UserMessage String text);

    @SystemMessage("你是一个可以调用工具的助手。必要时调用可用工具获取信息，再基于工具结果用中文简洁回答。")
    Result<String> chatWithTools(@UserMessage String question);
}
