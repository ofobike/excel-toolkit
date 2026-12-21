package com.toolkit.excel.ai.service.tool;

import com.toolkit.excel.excel.config.DemoAppProperties;
import com.toolkit.excel.ai.dto.response.RagQueryResponse;
import com.toolkit.excel.ai.dto.response.RagSource;
import com.toolkit.excel.ai.service.rag.RagService;
import com.toolkit.excel.excel.service.TestDataService;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * 供大模型调用的工具集合。
 * @Tool 的 description 会生成给模型的工具描述，@ToolParam 描述参数。
 */
@Component
public class AssistantTools {

    private static final Logger log = LoggerFactory.getLogger(AssistantTools.class);
    private static final DateTimeFormatter FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final DemoAppProperties demoAppProperties;
    private final RagService ragService;
    private final TestDataService testDataService;
    private final ObjectMapper objectMapper;

    public AssistantTools(DemoAppProperties demoAppProperties,
                          RagService ragService,
                          TestDataService testDataService,
                          ObjectMapper objectMapper) {
        this.demoAppProperties = demoAppProperties;
        this.ragService = ragService;
        this.testDataService = testDataService;
        this.objectMapper = objectMapper;
    }

    /**
     * 工具 1：查当前时间（可选参数）
     */
    @Tool(description = "获取当前日期和时间。当用户询问现在几点、今天日期、星期几时调用。")
    public String getCurrentTime(
            @ToolParam(description = "时区，例如 Asia/Shanghai；不传默认 Asia/Shanghai", required = false)
            String timeZone) {

        ZoneId zone;
        try {
            zone = (timeZone == null || timeZone.isBlank())
                    ? ZoneId.of("Asia/Shanghai")
                    : ZoneId.of(timeZone);
        } catch (Exception e) {
            return "参数错误：不支持的时区 " + timeZone + "，请使用标准时区，如 Asia/Shanghai、America/New_York";
        }
        String now = LocalDateTime.now(zone).format(FORMATTER);

        log.info("[TOOL_CALL] getCurrentTime timeZone={} result={}", zone, now);
        return "当前时间（" + zone + "）：" + now;
    }

    /**
     * 工具 2：读取 Nacos 配置（复用已有 DemoAppProperties）
     */
    @Tool(description = "读取当前 Nacos 配置中的 demo.app 配置，包括应用名 app-name、版本号 version、功能开关 feature-switch。")
    public String getNacosConfig() {
        try {
            String result = String.format(
                    "app-name=%s, version=%s, feature-switch=%s",
                    demoAppProperties.getAppName(),
                    demoAppProperties.getVersion(),
                    demoAppProperties.isFeatureSwitch());

            log.info("[TOOL_CALL] getNacosConfig result={}", result);
            return result;
        }catch (Exception e) {
            return "读取 Nacos 配置失败：" + e.getMessage();
        }

    }

    /**
     * 工具 3：检索知识库（复用已有 RagService.query）
     * 注意：RagService 内部会再调一次模型；最小示例先这样，后续可拆出“只检索不生成”的方法。
     */
    @Tool(description = "搜索知识库中已上传的文档（例如 BASICS_KNOWLEDGE.md），返回带引用来源的回答。当用户问题涉及知识库内容时调用。")
    public String searchKnowledgeBase(
            @ToolParam(description = "要检索的问题") String question,
            @ToolParam(description = "最多返回几条来源，默认 3，最大 5", required = false)
            Integer topK) {

        int k = (topK != null && topK > 0) ? Math.min(topK, 5) : 3;
        log.info("[TOOL_CALL] searchKnowledgeBase question={} topK={}", question, k);
        try {
            RagQueryResponse response = ragService.query(question, k);
            StringBuilder sb = new StringBuilder();
            sb.append(response.answer() == null ? "" : response.answer());

            if (response.sources() != null && !response.sources().isEmpty()) {
                sb.append("\n\n引用来源：");
                int index = 1;
                for (RagSource source : response.sources()) {
                    sb.append("\n").append(index++)
                            .append(". ").append(source.title())
                            .append("（score=").append(source.score()).append("）");
                }
            }
            return sb.toString();
        }catch (Exception e) {
            log.warn("[TOOL_CALL] searchKnowledgeBase 失败: {}", e.getMessage());
            return "知识库检索失败：" + e.getMessage() + "，请稍后重试或换个问法。";
        }
    }

    /**
     * 工具 4：生成 Excel 示例数据摘要（复用已有 TestDataService）
     */
    @Tool(description = "生成 Excel 示例数据并返回摘要。支持的数据类型：users（用户）、orders（订单）、employees（员工）。当用户需要测试数据、演示数据时调用。")
    public String generateExcelSampleData(
            @ToolParam(description = "数据类型：users / orders / employees") String dataType,
            @ToolParam(description = "生成数量，1~20，默认 3", required = false) Integer count) {

        int n = (count == null || count <= 0) ? 3 : Math.min(count, 20);
        String type = dataType == null ? "" : dataType.trim().toLowerCase();

        log.info("[TOOL_CALL] generateExcelSampleData dataType={} count={}", type, n);

        try {
            Object data = switch (type) {
                case "users" -> testDataService.generateUsers(n);
                case "orders" -> testDataService.generateOrders(n);
                case "employees" -> testDataService.generateEmployees(n);
                default -> throw new IllegalArgumentException(
                        "不支持的数据类型: " + dataType + "，可选 users / orders / employees");
            };

            String json = objectMapper.writeValueAsString(data);
            if (json.length() > 800) {
                json = json.substring(0, 800) + "...(截断)";
            }
            return "类型=" + type + "，数量=" + n + "，数据摘要=" + json;
        } catch (IllegalArgumentException e) {
            // 参数错误：返回可读错误，让模型可以告诉用户或换参数重试
            return "参数错误：" + e.getMessage();
        } catch (Exception e) {
            log.warn("[TOOL_CALL] generateExcelSampleData 失败: {}", e.getMessage());
            return "生成示例数据失败：" + e.getMessage();
        }
    }
}