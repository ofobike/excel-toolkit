package com.toolkit.excel.ai.advisor;

import com.toolkit.excel.ai.security.SensitiveDataMasker;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.stereotype.Component;

/**
 * 日志 Advisor：在 ChatClient 调用前后打印请求问题、响应答案、耗时。
 * 只实现 CallAdvisor，用于非流式调用；流式需要另外实现 StreamAdvisor。
 */
@Component
public class AiLoggingAdvisor implements CallAdvisor {

    private static final Logger log = LoggerFactory.getLogger(AiLoggingAdvisor.class);

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        long start = System.currentTimeMillis();

        String question = request.prompt().getInstructions().stream()
                .filter(message -> message.getMessageType() == MessageType.USER)
                .map(Message::getText)
                .findFirst()
                .orElse("");

        log.info("[AI_ADVISOR] 请求 → question={} messages={}",
                SensitiveDataMasker.maskAndTruncate(question, 200),
                request.prompt().getInstructions().size());

        ChatClientResponse response = chain.nextCall(request);

        long cost = System.currentTimeMillis() - start;
        String answer = "";
        if (response != null && response.chatResponse() != null
                && response.chatResponse().getResult() != null
                && response.chatResponse().getResult().getOutput() != null) {
            answer = response.chatResponse().getResult().getOutput().getText();
        }
        int answerChars = answer == null ? 0 : answer.length();

        log.info("[AI_ADVISOR] 响应 ← cost={}ms answerChars={} answer={}",
                cost, answerChars, SensitiveDataMasker.maskAndTruncate(answer, 200));
        return response;
    }

    @Override
    public String getName() {
        return "AiLoggingAdvisor";
    }

    @Override
    public int getOrder() {
        return 0;
    }
}