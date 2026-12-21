package com.toolkit.excel.ai.service.chat;

import jakarta.annotation.PreDestroy;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * SSE 流式输出服务：负责事件封装、心跳、超时、异常处理与客户端断开后的资源释放。
 */
@Service
public class SseStreamService {

    /** 连接超时：5 分钟，超时触发 onTimeout；默认 30 秒对 LLM 太短 */
    private static final long EMITTER_TIMEOUT_MS = Duration.ofMinutes(5).toMillis();
    /** 心跳间隔：15 秒发一次注释，防止代理/网关因空闲断开连接 */
    private static final long HEARTBEAT_INTERVAL_MS = Duration.ofSeconds(15).toMillis();

    private final ScheduledExecutorService heartbeatScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "sse-heartbeat");
        thread.setDaemon(true);
        return thread;
    });

    /**
     * 把模型增量文本流包装成 SSE 连接。
     * 事件协议：meta（会话信息）→ delta（增量文本，多条）→ done（完成）/ error（业务异常）。
     */
    public SseEmitter stream(Flux<String> deltaFlux, String conversationId) {
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        AtomicReference<Disposable> subscriptionRef = new AtomicReference<>();
        AtomicReference<ScheduledFuture<?>> heartbeatRef = new AtomicReference<>();
        AtomicBoolean closed = new AtomicBoolean(false);

        // 统一清理：取消心跳、取消上游模型订阅（客户端断开后不再继续消耗 token）
        Runnable cleanup = () -> {
            if (closed.compareAndSet(false, true)) {
                ScheduledFuture<?> heartbeat = heartbeatRef.get();
                if (heartbeat != null) {
                    heartbeat.cancel(true);
                }
                Disposable subscription = subscriptionRef.get();
                if (subscription != null && !subscription.isDisposed()) {
                    subscription.dispose();
                }
            }
        };

        emitter.onCompletion(cleanup);
        emitter.onTimeout(() -> {
            cleanup.run();
            emitter.complete();
        });
        emitter.onError(e -> cleanup.run());

        // 1. 先发 meta 事件，前端可拿到 conversationId
        sendEvent(emitter, "meta", Map.of("conversationId", conversationId == null ? "" : conversationId));

        // 2. 启动心跳（SSE 注释行，不触发前端事件）
        heartbeatRef.set(heartbeatScheduler.scheduleAtFixedRate(() -> {
            try {
                emitter.send(SseEmitter.event().comment("ping"));
            } catch (Exception e) {
                cleanup.run();
            }
        }, HEARTBEAT_INTERVAL_MS, HEARTBEAT_INTERVAL_MS, TimeUnit.MILLISECONDS));

        // 3. 订阅模型增量流
        Disposable subscription = deltaFlux.subscribe(
                delta -> {
                    if (delta != null && !delta.isEmpty() && !sendEvent(emitter, "delta", Map.of("content", delta))) {
                        cleanup.run();
                    }
                },
                error -> {
                    sendEvent(emitter, "error", Map.of("message", "生成失败：" + rootMessage(error)));
                    cleanup.run();
                    emitter.complete();   // 发完 error 正常关闭，避免 EventSource 自动重连
                },
                () -> {
                    sendEvent(emitter, "done", Map.of("conversationId", conversationId == null ? "" : conversationId));
                    cleanup.run();
                    emitter.complete();
                }
        );
        subscriptionRef.set(subscription);
        if (closed.get() && !subscription.isDisposed()) {
            subscription.dispose();
        }
        return emitter;
    }

    /** 参数非法等场景：返回一条 error 事件并结束 */
    public SseEmitter errorStream(String message) {
        SseEmitter emitter = new SseEmitter(0L);
        sendEvent(emitter, "error", Map.of("message", message));
        emitter.complete();
        return emitter;
    }

    private boolean sendEvent(SseEmitter emitter, String eventName, Map<String, Object> payload) {
        try {
            emitter.send(SseEmitter.event()
                    .name(eventName)
                    .data(payload, MediaType.APPLICATION_JSON));
            return true;
        } catch (IOException | IllegalStateException e) {
            return false;
        }
    }

    private String rootMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }

    @PreDestroy
    public void shutdown() {
        heartbeatScheduler.shutdownNow();
    }
}