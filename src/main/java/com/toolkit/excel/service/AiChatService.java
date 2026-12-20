package com.toolkit.excel.service;

import com.toolkit.excel.config.AiChatProperties;
import com.toolkit.excel.entity.ChatMessage;
import com.toolkit.excel.entity.ChatSessionResponse;
import com.toolkit.excel.entity.PersonInfo;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class AiChatService {

    /** conversationId 合法格式：1-64 位字母、数字、下划线或连字符，防止非法 key 写入 Redis */
    private static final Pattern CONVERSATION_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");

    private final ChatClient chatClient;
    private final ChatMemory chatMemory;
    /** 会话记忆 advisor 仅由多轮接口显式挂载，不注册为 Bean，避免污染单轮问答 */
    private final MessageChatMemoryAdvisor memoryAdvisor;
    private final AiChatProperties properties;   // 新增

    public AiChatService(ChatClient chatClient,
                         ChatMemory chatMemory,
                         AiChatProperties properties) {   // 构造注入
        this.chatClient = chatClient;
        this.chatMemory = chatMemory;
        this.memoryAdvisor = MessageChatMemoryAdvisor.builder(chatMemory).build();
        this.properties = properties;
    }

    /**
     * 统一构建 Prompt：system 角色模板 + user 模板 + 温度
     * {role}/{style}/{question} 由 Spring AI 的 StringTemplate 渲染。
     */
    private ChatClient.ChatClientRequestSpec buildPrompt(String question) {
        return chatClient.prompt()
                .system(s -> s.text(properties.getSystemPrompt())
                        .param("role", properties.getRole())
                        .param("style", properties.getStyle()))
                .user(u -> u.text(properties.getUserTemplate())
                        .param("question", question))
                .options(ChatOptions.builder()
                        .temperature(properties.getTemperature())
                        .build());
    }

    /**
     * 单轮问答：不挂载会话记忆 advisor，不使用也不产生 conversationId。
     *
     * @param question 用户问题
     * @return AI 回答
     */
    public String chat(String question) {
        return buildPrompt(question).call().content();
    }

    /**
     * 多轮问答：conversationId 为空时新建会话；非空时携带历史上下文。
     * 通过 advisors(memoryAdvisor) 挂载会话记忆，并传入 ChatMemory.CONVERSATION_ID 指定会话。
     */
    public ChatSessionResponse chatInSession(String conversationId, String question) {
        String cid = normalizeConversationId(conversationId);
        String answer = buildPrompt(question)
                .advisors(memoryAdvisor)
                .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, cid))
                .call()
                .content();
        return new ChatSessionResponse(cid, question, answer);
    }

    /**
     * 查询会话历史（仅返回用户和助手消息）
     */
    public List<ChatMessage> history(String conversationId) {
        String cid = validateConversationId(conversationId);
        return chatMemory.get(cid).stream()
                .filter(m -> m.getMessageType() == MessageType.USER
                        || m.getMessageType() == MessageType.ASSISTANT)
                .map(m -> new ChatMessage(m.getMessageType().name(), m.getText()))
                .toList();
    }

    /**
     * 清空会话记忆
     */
    public void clear(String conversationId) {
        chatMemory.clear(validateConversationId(conversationId));
    }

    /**
     * conversationId 为空时生成新会话 ID，否则校验格式。
     */
    private String normalizeConversationId(String conversationId) {
        if (conversationId == null || conversationId.isBlank()) {
            return UUID.randomUUID().toString().replace("-", "");
        }
        return validateConversationId(conversationId);
    }

    /**
     * 校验 conversationId 非空且符合格式要求。
     */
    private String validateConversationId(String conversationId) {
        if (conversationId == null || !CONVERSATION_ID_PATTERN.matcher(conversationId).matches()) {
            throw new IllegalArgumentException("conversationId 只能包含字母、数字、下划线和连字符，长度 1-64");
        }
        return conversationId;
    }

    /**
     * 单轮流式问答：返回文本增量流，不挂记忆 advisor
     */
    public Flux<String> streamChat(String question) {
        return buildPrompt(question).stream().content();
    }

    /**
     * 多轮流式问答：返回会话 ID + 文本增量流；未传 conversationId 时生成新会话
     */
    public StreamSession streamInSession(String conversationId, String question) {
        String cid = normalizeConversationId(conversationId);
        Flux<String> flux = buildPrompt(question)
                .advisors(memoryAdvisor)
                .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, cid))
                .stream()
                .content();
        return new StreamSession(cid, flux);
    }

    /** 流式会话封装：会话 ID 与增量文本流 */
    public record StreamSession(String conversationId, Flux<String> deltaFlux) {
    }

    /**
     * 结构化输出方式 1：ChatClient.entity(Class)
     * Spring AI 会自动附加格式指令并反序列化。
     */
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

    /**
     * 结构化输出方式 2：抽取数组
     * 用 ParameterizedTypeReference 保留泛型信息，避免 List<PersonInfo> 被擦除。
     */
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

    /**
     * 结构化输出方式 3：手动使用 BeanOutputConverter（理解原理用）
     * getFormat() 返回 JSON Schema + 格式说明，拼进 prompt 后自己调用 convert 解析。
     */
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
            // 模型没有按格式返回时的友好兜底
            throw new IllegalArgumentException("模型返回内容无法解析为结构化数据，请重试");
        }
    }
}
