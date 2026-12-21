package com.toolkit.excel.ai.advisor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.stereotype.Component;

/**
 * 演示 Advisor 顺序：order=10，比 AiLoggingAdvisor(order=0) 更内层。
 */
@Component
public class AiTraceAdvisor implements CallAdvisor {

    private static final Logger log = LoggerFactory.getLogger(AiTraceAdvisor.class);

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        log.info("[AI_TRACE] before, order=10");
        ChatClientResponse response = chain.nextCall(request);
        log.info("[AI_TRACE] after, order=10");
        return response;
    }

    @Override
    public String getName() {
        return "AiTraceAdvisor";
    }

    @Override
    public int getOrder() {
        return 10;
    }
}