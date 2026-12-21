package com.toolkit.excel.ai.service.workflow;

import com.toolkit.excel.ai.security.PromptSecurityGuard;
import com.toolkit.excel.ai.dto.response.WorkflowResponse;

import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.exception.GraphStateException;
import com.alibaba.cloud.ai.graph.state.strategy.AppendStrategy;
import com.alibaba.cloud.ai.graph.state.strategy.ReplaceStrategy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import static com.alibaba.cloud.ai.graph.StateGraph.END;
import static com.alibaba.cloud.ai.graph.StateGraph.START;
import static com.alibaba.cloud.ai.graph.action.AsyncEdgeAction.edge_async;
import static com.alibaba.cloud.ai.graph.action.AsyncNodeAction.node_async;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Spring AI Alibaba Graph 版多步骤编排：
 * StateGraph 节点 + 条件边 + 共享状态（OverAllState）
 */
@Service
public class WorkflowGraphService {

    private static final Logger log = LoggerFactory.getLogger(WorkflowGraphService.class);

    private final AgentWorkflowService workflowService;
    private final PromptSecurityGuard promptSecurityGuard;
    private final CompiledGraph compiledGraph;

    public WorkflowGraphService(AgentWorkflowService workflowService,
                                PromptSecurityGuard promptSecurityGuard) {
        this.workflowService = workflowService;
        this.promptSecurityGuard = promptSecurityGuard;
        try {
            this.compiledGraph = buildGraph();
        } catch (GraphStateException e) {
            throw new IllegalStateException("构建工作流图失败: " + e.getMessage(), e);
        }
    }

    /**
     * 构建并编译工作流图
     */
    private CompiledGraph buildGraph() throws GraphStateException {
        // 状态 key 的合并策略：普通字段覆盖，steps 追加
        StateGraph graph = new StateGraph(() -> Map.of(
                "question", new ReplaceStrategy(),
                "intents", new ReplaceStrategy(),
                "intentText", new ReplaceStrategy(),
                "route", new ReplaceStrategy(),
                "observation", new ReplaceStrategy(),
                "steps", new AppendStrategy(),
                "answer", new ReplaceStrategy()
        ));

        // 节点 1：意图分类，决定后续走哪个分支
        graph.addNode("classify", node_async(state -> {
            String question = state.value("question", String.class).orElse("");
            List<String> intents = workflowService.classifyAll(question);
            String intentText = String.join(",", intents);
            // 多意图 → 走 multi 节点；单意图 → 对应节点；闲聊 → chat
            String route = intents.size() > 1 ? "MULTI" : intents.get(0);

            log.info("[WORKFLOW_GRAPH] classify intents={} route={} traceId={}",
                    intents, route, MDC.get("traceId"));

            return Map.of(
                    "intents", intents,
                    "intentText", intentText,
                    "route", route,
                    "steps", List.of("classify → " + intentText)
            );
        }));

        // 节点 2：各分支节点（各自调用一个工具/检索）
        graph.addNode("time", node_async(state -> {
            String question = state.value("question", String.class).orElse("");
            String obs = workflowService.executeIntent("TIME", question);
            log.info("[WORKFLOW_GRAPH] execute TIME chars={} traceId={}",
                    obs == null ? 0 : obs.length(), MDC.get("traceId"));
            return Map.of("observation", obs == null ? "" : obs,
                    "steps", List.of("execute → TIME"));
        }));

        graph.addNode("config", node_async(state -> {
            String question = state.value("question", String.class).orElse("");
            String obs = workflowService.executeIntent("CONFIG", question);
            log.info("[WORKFLOW_GRAPH] execute CONFIG chars={} traceId={}",
                    obs == null ? 0 : obs.length(), MDC.get("traceId"));
            return Map.of("observation", obs == null ? "" : obs,
                    "steps", List.of("execute → CONFIG"));
        }));

        graph.addNode("knowledge", node_async(state -> {
            String question = state.value("question", String.class).orElse("");
            String obs = workflowService.executeIntent("KNOWLEDGE", question);
            log.info("[WORKFLOW_GRAPH] execute KNOWLEDGE chars={} traceId={}",
                    obs == null ? 0 : obs.length(), MDC.get("traceId"));
            return Map.of("observation", obs == null ? "" : obs,
                    "steps", List.of("execute → KNOWLEDGE"));
        }));

        graph.addNode("data", node_async(state -> {
            String question = state.value("question", String.class).orElse("");
            String obs = workflowService.executeIntent("DATA", question);
            log.info("[WORKFLOW_GRAPH] execute DATA chars={} traceId={}",
                    obs == null ? 0 : obs.length(), MDC.get("traceId"));
            return Map.of("observation", obs == null ? "" : obs,
                    "steps", List.of("execute → DATA"));
        }));

        graph.addNode("chat", node_async(state -> {
            log.info("[WORKFLOW_GRAPH] execute CHAT（无需工具） traceId={}", MDC.get("traceId"));
            return Map.of("observation", "",
                    "steps", List.of("execute → CHAT（无需调用工具）"));
        }));

        // 多意图节点：一次执行多个工具
        graph.addNode("multi", node_async(state -> {
            String question = state.value("question", String.class).orElse("");
            String intentText = state.value("intentText", String.class).orElse("CHAT");
            List<String> intents = List.of(intentText.split(","));

            List<String> observations = new ArrayList<>();
            List<String> steps = new ArrayList<>();
            for (String intent : intents) {
                String obs = workflowService.executeIntent(intent, question);
                observations.add("【" + intent + "】" + (obs == null ? "" : obs));
                steps.add("execute → " + intent);
                log.info("[WORKFLOW_GRAPH] multi execute intent={} chars={} traceId={}",
                        intent, obs == null ? 0 : obs.length(), MDC.get("traceId"));
            }
            return Map.of(
                    "observation", String.join("\n\n", observations),
                    "steps", steps
            );
        }));

        // 节点 3：汇总生成最终回答
        graph.addNode("summarize", node_async(state -> {
            String question = state.value("question", String.class).orElse("");
            String intentText = state.value("intentText", String.class).orElse("CHAT");
            String observation = state.value("observation", String.class).orElse("");
            String answer = workflowService.summarize(question, intentText, observation);
            log.info("[WORKFLOW_GRAPH] summarize answerChars={} traceId={}",
                    answer == null ? 0 : answer.length(), MDC.get("traceId"));
            return Map.of(
                    "answer", answer == null ? "" : answer,
                    "steps", List.of("summarize → 生成最终回答")
            );
        }));

        // 边：START → classify → 条件分支 → 各分支 → summarize → END
        graph.addEdge(START, "classify")
                .addConditionalEdges("classify",
                        edge_async(state -> state.value("route", String.class).orElse("CHAT")),
                        Map.of(
                                "TIME", "time",
                                "CONFIG", "config",
                                "KNOWLEDGE", "knowledge",
                                "DATA", "data",
                                "CHAT", "chat",
                                "MULTI", "multi"
                        ))
                .addEdge("time", "summarize")
                .addEdge("config", "summarize")
                .addEdge("knowledge", "summarize")
                .addEdge("data", "summarize")
                .addEdge("chat", "summarize")
                .addEdge("multi", "summarize")
                .addEdge("summarize", END);

        return graph.compile();
    }

    /**
     * 执行工作流图
     */
    public WorkflowResponse run(String question) {
        promptSecurityGuard.assertSafeUserInput(question);

        // 每次给不同 threadId，避免 Graph 复用上次执行状态
        RunnableConfig config = RunnableConfig.builder()
                .threadId(UUID.randomUUID().toString())
                .build();

        try {
            Optional<OverAllState> resultOpt =
                    compiledGraph.invoke(Map.of("question", question), config);

            OverAllState state = resultOpt.orElseThrow(
                    () -> new IllegalStateException("工作流未返回结果"));

            String answer = state.value("answer", String.class).orElse("");
            String intentText = state.value("intentText", String.class).orElse("");
            List<?> rawSteps = state.value("steps", List.class).orElse(List.of());
            List<String> steps = rawSteps.stream().map(String::valueOf).toList();

            return new WorkflowResponse(question, intentText, steps, answer);
        } catch (Exception e) {
            log.error("[WORKFLOW_GRAPH] 执行失败: {}", e.getMessage(), e);
            throw new IllegalStateException("工作流执行失败：" + e.getMessage(), e);
        }
    }
}