package com.toolkit.excel.ai.security;

import java.util.regex.Pattern;

/**
 * 日志敏感信息脱敏工具
 */
public final class SensitiveDataMasker {

    private SensitiveDataMasker() {
    }

    private static final Pattern ID_CARD = Pattern.compile("\\d{17}[\\dXx]");
    private static final Pattern PHONE = Pattern.compile("1[3-9]\\d{9}");
    private static final Pattern EMAIL = Pattern.compile(
            "([A-Za-z0-9._%+-]+)@([A-Za-z0-9.-]+\\.[A-Za-z]{2,})");
    private static final Pattern API_KEY = Pattern.compile(
            "(?i)(sk-[A-Za-z0-9_-]{8,}|api[_-]?key\\s*[=:]\\s*\\S+)");

    public static String mask(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String result = text;
        result = ID_CARD.matcher(result).replaceAll("**************");
        result = PHONE.matcher(result).replaceAll("1**********");
        result = EMAIL.matcher(result).replaceAll("***@$2");
        result = API_KEY.matcher(result).replaceAll("***MASKED***");
        return result;
    }

    public static String maskAndTruncate(String text, int maxLen) {
        if (text == null) {
            return null;
        }
        String masked = mask(text);
        if (masked.length() <= maxLen) {
            return masked;
        }
        return masked.substring(0, maxLen) + "...";
    }
}