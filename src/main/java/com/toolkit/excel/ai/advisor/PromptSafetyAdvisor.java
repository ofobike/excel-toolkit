package com.toolkit.excel.ai.advisor;

import com.toolkit.excel.ai.security.PromptSecurityGuard;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.stereotype.Component;

/**
 * 输入安全 Advisor：order=-100，最外层，在日志 Advisor 之前检查用户问题
 */
@Component
public class PromptSafetyAdvisor implements CallAdvisor {

    private final PromptSecurityGuard guard;

    public PromptSafetyAdvisor(PromptSecurityGuard guard) {
        this.guard = guard;
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        String question = request.prompt().getInstructions().stream()
                .filter(message -> message.getMessageType() == MessageType.USER)
                .map(Message::getText)
                .findFirst()
                .orElse("");

        guard.assertSafeUserInput(question);
        return chain.nextCall(request);
    }

    @Override
    public String getName() {
        return "PromptSafetyAdvisor";
    }

    @Override
    public int getOrder() {
        return -100;   // 最外层，先做安全检查
    }
}