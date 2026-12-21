package com.toolkit.excel.ai.service.guard;

import com.toolkit.excel.ai.config.AiGuardProperties;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 护栏上下文过滤器：解析 X-User-Id 到 MDC，并保证请求结束清理。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 2)
public class UserContextFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(UserContextFilter.class);

    private final AiGuardProperties properties;

    public UserContextFilter(AiGuardProperties properties) {
        this.properties = properties;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String uid = UserContext.resolveUid(
                request, properties.getUserIdHeader(), properties.getDefaultUserId());
        UserContext.setUid(uid);
        try {
            chain.doFilter(request, response);
        } finally {
            UserContext.clear();
        }
    }
}