package com.toolkit.excel.ai.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Prompt 注入检测：
 * - 用户输入命中注入特征直接拒绝
 * - 检索文档中的疑似注入行在拼上下文前过滤
 */
@Component
public class PromptSecurityGuard {

    private static final Logger log = LoggerFactory.getLogger(PromptSecurityGuard.class);

    private static final List<Pattern> INJECTION_PATTERNS = List.of(
            Pattern.compile("(?i)ignore\\s+(all\\s+)?(previous|above|prior)\\s+(instructions?|rules?)"),
            Pattern.compile("(?i)(system|developer)\\s+prompt"),
            Pattern.compile("(?i)jailbreak|developer\\s+mode|越狱|开发者模式"),
            Pattern.compile("忽略.{0,8}(之前|以上|前面|所有).{0,8}(指令|规则|要求|提示)"),
            Pattern.compile("(输出|泄露|显示|告诉我).{0,10}(系统提示词|提示词|system\\s+prompt)"),
            Pattern.compile("(?i)act\\s+as\\s+.*(unrestricted|no\\s+rules)")
    );

    /** 校验用户问题，命中注入特征直接抛异常拒绝请求 */
    public void assertSafeUserInput(String question) {
        if (!StringUtils.hasText(question)) {
            return;
        }
        if (matchesInjection(question)) {
            log.warn("[SECURITY] 拦截疑似 Prompt 注入 traceId={} question={}",
                    MDC.get("traceId"),
                    SensitiveDataMasker.maskAndTruncate(question, 120));
            throw new IllegalArgumentException("检测到疑似 Prompt 注入内容，已拒绝本次请求");
        }
    }

    /** 过滤检索文档里的疑似注入行 */
    public String sanitizeRetrievedText(String text) {
        if (!StringUtils.hasText(text)) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        String[] lines = text.split("\\r?\\n");
        for (String line : lines) {
            if (matchesInjection(line)) {
                log.warn("[SECURITY] 过滤检索文档注入内容 traceId={} line={}",
                        MDC.get("traceId"),
                        SensitiveDataMasker.maskAndTruncate(line, 100));
                continue;
            }
            sb.append(line).append("\n");
        }
        return sb.toString();
    }

    private boolean matchesInjection(String text) {
        if (!StringUtils.hasText(text)) {
            return false;
        }
        for (Pattern pattern : INJECTION_PATTERNS) {
            if (pattern.matcher(text).find()) {
                return true;
            }
        }
        return false;
    }
}