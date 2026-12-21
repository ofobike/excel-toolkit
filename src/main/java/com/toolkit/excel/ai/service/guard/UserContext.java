package com.toolkit.excel.ai.service.guard;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.MDC;

import java.util.regex.Pattern;

/**
 * 当前请求的用户上下文：uid 保存到 MDC，供缓存/限流/预算按 uid 分桶。
 */
public final class UserContext {

    private UserContext() {
    }

    public static final String REQUEST_ATTR_UID = "AI_GUARD_UID";

    private static final Pattern UID_PATTERN =
            Pattern.compile("^[A-Za-z0-9._-]{1,64}$");

    public static final String DEFAULT_UID = "anonymous";

    /**
     * 从请求头读取 X-User-Id，校验格式后放入 request attribute 和 MDC。
     */
    public static String resolveUid(HttpServletRequest request,
                                    String headerName,
                                    String defaultUid) {
        Object cached = request.getAttribute(REQUEST_ATTR_UID);
        if (cached != null) {
            return cached.toString();
        }

        String header = request.getHeader(headerName);
        String uid;
        if (header != null && UID_PATTERN.matcher(header.trim()).matches()) {
            uid = header.trim();
        } else if (defaultUid != null && !defaultUid.isBlank()) {
            uid = defaultUid;
        } else {
            uid = DEFAULT_UID;
        }

        request.setAttribute(REQUEST_ATTR_UID, uid);
        return uid;
    }

    /** 写入 MDC */
    public static void setUid(String uid) {
        MDC.put("uid", uid);
    }

    /** 读取当前请求 uid（异步/无上下文时兜底 anonymous） */
    public static String currentUid() {
        String uid = MDC.get("uid");
        if (uid == null || uid.isBlank()) {
            return DEFAULT_UID;
        }
        return uid;
    }

    /** 清理 MDC，防止线程复用串 uid */
    public static void clear() {
        MDC.remove("uid");
    }
}