package com.toolkit.excel.ai.service.workflow;

import com.toolkit.excel.ai.security.PromptSecurityGuard;
import com.toolkit.excel.ai.dto.response.RagQueryResponse;
import com.toolkit.excel.ai.dto.response.WorkflowResponse;
import com.toolkit.excel.ai.service.tool.AssistantTools;
import com.toolkit.excel.ai.service.rag.RagService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 手写多步骤编排：
 * 1. classifyAll  识别一个或多个意图
 * 2. executeAll   逐个执行对应工具（1 个工具或 2 个工具都支持）
 * 3. summarize    合并各步骤结果，生成最终回答
 */
@Service
public class AgentWorkflowService {

    private static final Logger log = LoggerFactory.getLogger(AgentWorkflowService.class);

    private final ChatClient chatClient;
    private final AssistantTools assistantTools;
    private final RagService ragService;
    private final PromptSecurityGuard promptSecurityGuard;

    public AgentWorkflowService(ChatClient chatClient,
                                AssistantTools assistantTools,
                                RagService ragService,
                                PromptSecurityGuard promptSecurityGuard) {
        this.chatClient = chatClient;
        this.assistantTools = assistantTools;
        this.ragService = ragService;
        this.promptSecurityGuard = promptSecurityGuard;
    }

    public WorkflowResponse run(String question) {
        promptSecurityGuard.assertSafeUserInput(question);

        List<String> steps = new ArrayList<>();

        // 步骤 1：识别所有意图（可能 1 个，也可能多个）
        List<String> intents = classifyAll(question);
        String intentText = String.join(",", intents);
        steps.add("classify → " + intentText);
        log.info("[WORKFLOW] step=classify intents={} traceId={}",
                intents, MDC.get("traceId"));

        // 步骤 2：逐个执行对应工具，每个工具单独记步骤和日志
        List<String> observations = executeAll(intents, question, steps);

        // 步骤 3：汇总所有工具结果生成最终回答
        String mergedObservation = String.join("\n\n", observations);
        String answer = summarize(question, intentText, mergedObservation);
        steps.add("summarize → 生成最终回答");
        log.info("[WORKFLOW] step=summarize intentCount={} answerChars={}",
                intents.size(), answer == null ? 0 : answer.length());

        return new WorkflowResponse(question, intentText, steps, answer);
    }

    /**
     * 多意图分类：把所有命中的意图都收集起来，而不是命中第一个就 return。
     * 支持同时命中 1 个或多个意图。
     */
    public List<String> classifyAll(String question) {
        String q = question == null ? "" : question.toLowerCase();
        List<String> intents = new ArrayList<>();

        if (q.contains("几点") || q.contains("时间") || q.contains("日期") || q.contains("星期")) {
            intents.add("TIME");
        }
        if (q.contains("nacos") || q.contains("配置") || q.contains("版本") || q.contains("开关")) {
            intents.add("CONFIG");
        }
        if (q.contains("知识库") || q.contains("文档") || q.contains("记忆") || q.contains("rag")
                || q.contains("怎么实现") || q.contains("是什么")) {
            intents.add("KNOWLEDGE");
        }
        if (q.contains("生成") || q.contains("测试数据") || q.contains("用户数据") || q.contains("订单")) {
            intents.add("DATA");
        }

        // 都没有命中 → 闲聊，不调用工具
        if (intents.isEmpty()) {
            intents.add("CHAT");
        }
        return intents;
    }

    /**
     * 按意图列表逐个执行，每个意图对应一个工具/检索；
     * 单个工具失败不影响其他工具继续执行。
     */
    private List<String> executeAll(List<String> intents, String question, List<String> steps) {
        List<String> observations = new ArrayList<>();

        for (String intent : intents) {
            String observation = executeIntent(intent, question);
            int obsLen = observation == null ? 0 : observation.length();

            observations.add("【" + intent + "】" + observation);

            if ("CHAT".equals(intent)) {
                steps.add("execute → CHAT（无需调用工具）");
            } else {
                steps.add("execute → " + intent + "（结果长度 " + obsLen + "）");
            }

            log.info("[WORKFLOW] execute intent={} observationChars={} traceId={}",
                    intent, obsLen, MDC.get("traceId"));
        }

        return observations;
    }

    /** 单个意图对应的工具/检索执行 */
    public String executeIntent(String intent, String question) {
        try {
            return switch (intent) {
                case "TIME" -> assistantTools.getCurrentTime(null);
                case "CONFIG" -> assistantTools.getNacosConfig();
                case "KNOWLEDGE" -> {
                    RagQueryResponse rag = ragService.query(question, 3);
                    yield rag.answer();
                }
                case "DATA" -> assistantTools.generateExcelSampleData(
                        question.contains("订单") ? "orders" : "users", 3);
                default -> "";
            };
        } catch (Exception e) {
            log.warn("[WORKFLOW] executeIntent 失败 intent={} error={}", intent, e.getMessage());
            return "步骤执行失败：" + e.getMessage();
        }
    }

    /** 汇总所有工具结果生成最终回答 */
    public String summarize(String question, String intentText, String observation) {
        String system = """
                你是任务汇总助手。
                根据用户问题和子步骤执行结果生成最终回答；
                如果有多个子步骤结果，请分别说明每一部分；
                如果某个步骤失败，如实说明失败原因，不要编造数据；
                不要编造执行结果中没有的数据。
                """;

        String observationText = (observation == null || observation.isBlank())
                ? "（无额外执行结果，直接回答用户问题）"
                : observation;

        ChatResponse response = chatClient.prompt()
                .system(system)
                .user(u -> u.text("用户问题：{question}\n识别意图：{intent}\n子步骤执行结果：{observation}")
                        .param("question", question)
                        .param("intent", intentText)
                        .param("observation", observationText))
                .options(ChatOptions.builder()
                        .temperature(0.2)
                        .build())
                .call()
                .chatResponse();

        return response.getResult().getOutput().getText();
    }
}