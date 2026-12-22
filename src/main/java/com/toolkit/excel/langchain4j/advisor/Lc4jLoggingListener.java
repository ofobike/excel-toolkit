package com.toolkit.excel.langchain4j.advisor;

import dev.langchain4j.model.chat.listener.ChatModelErrorContext;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.listener.ChatModelRequestContext;
import dev.langchain4j.model.chat.listener.ChatModelResponseContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class Lc4jLoggingListener  implements ChatModelListener {
    private static final Logger log = LoggerFactory.getLogger(Lc4jLoggingListener.class);
    @Override
    public void onRequest(ChatModelRequestContext requestContext) {
        requestContext.attributes().put("startTime", System.currentTimeMillis());
        log.info("[LC4J_LISTENER] 1. onRequest messages={}",
                requestContext.chatRequest().messages().size());
    }

    @Override
    public void onResponse(ChatModelResponseContext responseContext) {
        Long start = (Long) responseContext.attributes().get("startTime");
        long costMs = start == null ? 0 : System.currentTimeMillis() - start;
        log.info("[LC4J_LISTENER] 2. onResponse cost={}ms tokenUsage={}",
                costMs, responseContext.chatResponse().tokenUsage());
    }

    @Override
    public void onError(ChatModelErrorContext errorContext) {
        log.error("[LC4J_LISTENER] onError error={}", errorContext.error().getMessage());
    }
}
