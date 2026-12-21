package com.toolkit.excel.ai.advisor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

/**
 * 流式日志 Advisor：CallAdvisor 只能拦 .call()，流式需要 StreamAdvisor。
 */
@Component
public class AiStreamLoggingAdvisor implements StreamAdvisor {

    private static final Logger log = LoggerFactory.getLogger(AiStreamLoggingAdvisor.class);

    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest request,
                                                 StreamAdvisorChain chain) {
        long start = System.currentTimeMillis();
        log.info("[AI_STREAM_ADVISOR] 流式请求开始");

        return chain.nextStream(request)
                .doOnNext(resp -> log.debug("[AI_STREAM_ADVISOR] chunk received"))
                .doOnComplete(() -> log.info("[AI_STREAM_ADVISOR] 流式完成 cost={}ms",
                        System.currentTimeMillis() - start))
                .doOnError(err -> log.warn("[AI_STREAM_ADVISOR] 流式异常: {}",
                        err.getMessage()));
    }

    @Override
    public String getName() {
        return "AiStreamLoggingAdvisor";
    }

    @Override
    public int getOrder() {
        return 0;
    }
}