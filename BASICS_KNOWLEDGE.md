# 阶段一基础知识总结：Spring AI 问答基础与前端配套

> 适用场景：面试前快速记忆、动手复述项目链路。
>
> 对应项目：后端 `E:\AI\excel-toolkit`（Spring Boot 3.5.16 + Spring AI 1.1.2 + Nacos + Redis），前端 `E:\AI\sqlbot`（Vue 3 + Vite + Pinia + Vue Router + Axios）。
>
> 文档内所有类名、路径、配置项均与当前项目代码一致；前端路径以 `sqlbot/` 开头，后端路径相对 `excel-toolkit/` 根目录。

---

## 目录

- [0. 一页纸总览](#0-一页纸总览)
- [1. 模型接入与分层](#1-模型接入与分层)
- [2. 多轮会话记忆](#2-多轮会话记忆)
- [3. SSE 流式输出](#3-sse-流式输出)
- [4. 结构化输出](#4-结构化输出)
- [5. Prompt 工程](#5-prompt-工程)
- [6. 工程治理](#6-工程治理)
- [7. 前端配套](#7-前端配套)
- [8. 面试速记](#8-面试速记)

---

## 0. 一页纸总览

**一句话定位**：在 Excel Toolkit 后端里用 Spring AI 接入 OpenAI 兼容大模型（硅基流动），提供单轮问答、多轮会话记忆、SSE 流式输出、结构化抽取、Token 用量统计；前端 `sqlbot` 新增 Agent 模块（7 个页面）做展示与联调。

**两条核心链路**

```
单轮非流式：
POST /api/chat/ask
  → OpenAIChatController.ask (@Valid ChatRequest)
  → AiChatService.chat → executeWithRetry → buildPrompt(question).call().chatResponse()
  → recordUsage → ChatResponse(question, answer)
  → ApiResponse.ok(...)

多轮流式（SSE）：
GET /api/chat/session/stream?question=...&conversationId=...
  → ChatSessionController.stream
  → AiChatService.streamInSession
      buildPrompt + advisors(memoryAdvisor) + param(ChatMemory.CONVERSATION_ID, cid)
      .stream().chatResponse().timeout(streamTimeout).map(getText)
  → SseStreamService.stream(flux, cid)
  → meta → delta... → done / error
  → 前端 AgentStream.vue EventSource 监听并追加内容
```

**后端包结构（`com.toolkit.excel`）**

| 层 | 关键类 | 职责 |
| --- | --- | --- |
| `config` | `AiChatConfig`、`AiChatProperties`、`ChatRateLimitFilter`、`RequestLogFilter` | ChatClient/ChatMemory Bean、`app.ai.*` 配置绑定、限流、日志 traceId |
| `service` | `AiChatService`、`SseStreamService`、`TokenUsageTracker` | 提示词组装与模型调用、SSE 封装、Token 统计 |
| `controller` | `OpenAIChatController`、`ChatSessionController`、`StructuredChatController`、`UsageController`、`ChatExceptionHandler` | REST 接口、统一异常处理 |
| `entity` | `ApiResponse`、`ChatRequest`、`ChatResponse`、`ChatSessionResponse`、`ChatMessage`、`PersonInfo` | 全部为 Java `record` |
| `repository` | `RedisChatMemoryRepository` | 实现 `ChatMemoryRepository`，Redis 持久化记忆 |

**依赖与版本速记**

- Spring Boot `3.5.16`、Java `17`（pom 中 `java.version=17`）
- Spring AI BOM `1.1.2`，依赖 `spring-ai-starter-model-openai`
- Spring Cloud `2025.0.3`、Spring Cloud Alibaba `2025.0.0.0`、`nacos-client` 固定 `2.5.1`（兼容 Nacos 2.2.0 服务端）
- `spring-boot-starter-web`、`spring-boot-starter-validation`、`spring-boot-starter-data-redis`
- 服务名 `excel-backend`，端口 `8088`；Nacos 配置 `excel-backend.yaml`（group `DEFAULT_GROUP`）

---

## 1. 模型接入与分层

### 1.1 接入方式：OpenAI Starter

`pom.xml`：

```xml
<dependency>
    <groupId>org.springframework.ai</groupId>
    <artifactId>spring-ai-starter-model-openai</artifactId>
</dependency>
```

- 硅基流动等 OpenAI 兼容平台通过 `spring.ai.openai.base-url` / `api-key` / `chat.options.model` 接入，**starter 自动装配**出 `OpenAiChatModel`，再基于它自动装配 `ChatClient.Builder`。
- 项目把模型接入配置与业务配置都放在 Nacos（`spring.config.import: nacos:excel-backend.yaml`），仓库里不保存明文密钥；密钥可用环境变量覆盖（见 6.5）。
- `application.yml` 启动时从 Nacos 拉取配置；容器中 Nacos 地址用 `NACOS_ADDR=nacos:8848` 覆盖默认的 `127.0.0.1:8848`。

### 1.2 Config / Service / Controller / Entity 分层

```java
// config/AiChatConfig.java —— 只建 Bean，不固化提示词
@Configuration
public class AiChatConfig {
    @Bean
    public ChatMemory chatMemory(ChatMemoryRepository repository, AiChatProperties properties) {
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(repository)
                .maxMessages(properties.getMemory().getMaxMessages())
                .build();
    }

    @Bean
    public ChatClient chatClient(ChatClient.Builder builder) {
        return builder.build();   // 不 defaultSystem，system prompt 每次请求动态取
    }
}
```

分层职责：

- **config**：Bean 装配与配置绑定。`AiChatConfig`、`AiChatProperties`（`@ConfigurationProperties(prefix = "app.ai")` + `@RefreshScope`）、`ChatRateLimitFilter`、`RequestLogFilter`。
- **service**：业务编排。`AiChatService` 负责组装 Prompt、挂记忆 Advisor、重试、Token 记录；`SseStreamService` 负责 SSE 协议；`TokenUsageTracker` 负责内存统计。
- **controller**：只做参数接收、校验、调用 service、包装 `ApiResponse`，不写业务逻辑。
- **entity**：请求/响应/领域对象，统一用 `record`（不可变、字段即 JSON key）。
- **repository**：`RedisChatMemoryRepository` 实现 `ChatMemoryRepository`，隔离存储细节。

### 1.3 ChatClient 用法速记

```java
ChatClient.ChatClientRequestSpec spec = chatClient.prompt()
        .system(s -> s.text(properties.getSystemPrompt())
                .param("role", properties.getRole())
                .param("style", properties.getStyle()))
        .user(u -> u.text(properties.getUserTemplate())
                .param("question", question))
        .options(ChatOptions.builder()
                .temperature(properties.getTemperature())
                .build());

String answer = spec.call().chatResponse().getResult().getOutput().getText();
```

- `.call()`：同步阻塞；`.stream()`：返回 `Flux<ChatResponse>`（流式）。
- `.content()`：直接拿文本；`.chatResponse()`：拿完整 `ChatResponse`，可读取 `metadata.getUsage()` 做 Token 统计。
- `.entity(X.class)`：结构化输出（见第 4 节）。
- `.advisors(...)`：挂载 Advisor（多轮才挂记忆 Advisor，见第 2 节）。

### 1.4 统一返回结构 `ApiResponse`

```java
public record ApiResponse<T>(boolean success, String message, T data) {
    public static <T> ApiResponse<T> ok(T data) { return new ApiResponse<>(true, "请求成功", data); }
    public static <T> ApiResponse<T> fail(String message) { return new ApiResponse<>(false, message, null); }
    public static <T> ApiResponse<T> ok(String message, T data) { return new ApiResponse<>(true, message, data); }
}
```

- 统一字段：`success` / `message` / `data`。
- 前端 `api/agent.js` 用 `ensureSuccess(res)` 检查 `res.success === false` 抛错，再取 `res.data`。
- 注意：`ChatExceptionHandler` 返回 `ApiResponse.fail(...)` 时 HTTP 状态仍是 200，业务失败靠 `success=false` 判断（限流 429 是唯一直接改 HTTP 状态码的场景）。

### 1.5 参数校验

`entity/ChatRequest.java`：

```java
public record ChatRequest(
        @NotBlank(message = "question 不能为空")
        @Size(max = 2000, message = "question 长度不能超过 2000 字")
        String question,

        // 不传或传空字符串表示新会话，由后端生成 conversationId
        @Size(max = 64, message = "conversationId 长度不能超过 64")
        @Pattern(regexp = "^$|^[A-Za-z0-9_-]{1,64}$",
                message = "conversationId 只能包含字母、数字、下划线和连字符")
        String conversationId) {
}
```

- Controller 入参加 `@Valid @RequestBody ChatRequest request`。
- 流式 GET 接口不走 `@Valid`，而是在 Controller 里手动判断 `question` 为空，返回 `sseStreamService.errorStream("question 不能为空")`，因为响应类型是 `text/event-stream`，不能用 JSON 错误体。
- `conversationId` 正则白名单：既允许空串（新会话），又防止非法字符拼进 Redis key。

### 1.6 统一异常处理

```java
@RestControllerAdvice(assignableTypes = {
        OpenAIChatController.class,
        ChatSessionController.class,
        StructuredChatController.class
})
public class ChatExceptionHandler {
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ApiResponse<Void> handleValidation(MethodArgumentNotValidException e) { ... 取首条错误 ... }

    @ExceptionHandler(IllegalArgumentException.class)
    public ApiResponse<Void> handleIllegalArgument(IllegalArgumentException e) { ... }

    @ExceptionHandler(Exception.class)
    public ApiResponse<Void> handleException(Exception e) {
        return ApiResponse.fail("问答服务异常：" + e.getMessage());
    }
}
```

- 用 `assignableTypes` **限定只作用于聊天相关 Controller**，不影响其他 Excel 接口。
- 三类异常：Bean Validation 校验失败（`MethodArgumentNotValidException`）、业务参数非法（`IllegalArgumentException`，如 conversationId 格式错误、Converter 解析失败）、兜底 `Exception`。
- 流式接口的异常在 `SseStreamService` 中通过 SSE `error` 事件返回，不走这里。

### 1.7 接口清单（阶段一）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/chat/ask` | 单轮问答（不读写记忆） |
| GET | `/api/chat/stream?question=` | 单轮流式（SSE） |
| POST | `/api/chat/session/ask` | 多轮问答（`conversationId` 可空，为空则新建） |
| GET | `/api/chat/session/history?conversationId=` | 查询会话历史（只返回 USER/ASSISTANT） |
| DELETE | `/api/chat/session/history?conversationId=` | 清空会话记忆 |
| GET | `/api/chat/session/stream?question=&conversationId=` | 多轮流式（SSE） |
| POST | `/api/chat/structured/person` | 结构化：单个人物（`.entity(PersonInfo.class)`） |
| POST | `/api/chat/structured/persons` | 结构化：人物数组（`ParameterizedTypeReference`） |
| POST | `/api/chat/structured/person/manual` | 结构化：手动 `BeanOutputConverter` |
| GET | `/api/chat/usage` | Token 用量快照 |
| GET | `/api/nacos-config/get` | Nacos `demo.app.*` 动态配置示例 |

> 所有 Chat Controller 都有 `@CrossOrigin(origins = "*")`，本地开发前端 `http://localhost:8080` 直连 `http://localhost:8088` 不跨域受阻。

---

## 2. 多轮会话记忆

### 2.1 核心前提：LLM 本身无状态

- 模型每次推理只看本次请求传入的 `Prompt`，服务端不保存上次对话。
- 多轮 = 应用层把历史 `user`/`assistant` 消息按顺序取出来，和本轮问题一起拼进 Prompt 发给模型。
- **对话历史 vs 会话记忆**：历史是全量存档（审计/回放/展示）；记忆是本次真正注入模型的上下文窗口，受条数/Token 预算限制。

### 2.2 四个组件与职责

| 组件 | 本项目实现 | 职责 |
| --- | --- | --- |
| `ChatMemory` | `MessageWindowChatMemory`（`AiChatConfig` 中构建） | 记忆策略接口：`add`/`get`/`clear`；滑动窗口裁剪 |
| `ChatMemoryRepository` | `RedisChatMemoryRepository` | 存储层：按 conversationId 读写/删除消息列表 |
| `MessageChatMemoryAdvisor` | `AiChatService` 构造函数中 `builder(chatMemory).build()` | 调用前读历史注入 Prompt，调用后保存本轮 user + assistant |
| `conversationId` | 后端生成或前端回传 | 会话隔离的 key |

关键配置：

```java
// AiChatConfig
MessageWindowChatMemory.builder()
        .chatMemoryRepository(repository)
        .maxMessages(properties.getMemory().getMaxMessages())   // 默认 20 条
        .build();
```

```yaml
# Nacos app.ai.* 对应默认值（AiChatProperties）
app:
  ai:
    memory:
      max-messages: 20
      ttl: 7d
```

> 记忆 Advisor **不注册为 Bean**，也不放进 `defaultAdvisors`，只在多轮方法里显式挂载：

```java
// 多轮：挂记忆 advisor，并传 CONVERSATION_ID
buildPrompt(question)
        .advisors(memoryAdvisor)
        .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, cid))
        .call().chatResponse();
```

为什么不能放进 `defaultAdvisors`：

1. 单轮调用也会走记忆 Advisor，而它没有默认会话 ID，不传 `conversationId` 会抛 `IllegalArgumentException`；
2. 即使传了，单轮请求也会被写进记忆，造成会话串台/数据污染。

### 2.3 Redis 存储设计（`RedisChatMemoryRepository`）

- key：`KEY_PREFIX + conversationId`，其中 `KEY_PREFIX = "ai:chat:memory"`，即 `ai:chat:memory{cid}`（前缀末尾没有冒号）。
- value：`StoredMessage[]` 的 JSON 数组，`StoredMessage(role, content)` 只存精简字段；读取时按 `MessageType` 还原 `UserMessage` / `AssistantMessage` / `SystemMessage`。
- TTL：从 `properties.getMemory().getTtl()` 读取，默认 `Duration.ofDays(7)`；每次 `saveAll` 用 `opsForValue().set(key, json, ttl)` 写入，**每次写入重置 7 天**，实现滑动续期。
- `findByConversationId`：key 不存在返回 `List.of()`；解析失败抛 `IllegalStateException("会话记忆解析失败: " + conversationId, e)`。
- `saveAll`：消息为空时转为删除 key，避免残留空数组。
- `findConversationIds`：用 `SCAN`（`ScanOptions.match(KEY_PREFIX + "*").count(100)`）而不是 `KEYS`，避免阻塞 Redis。
- 不开启 Jackson 多态类型，避免反序列化漏洞和类版本兼容问题。

```java
@Override
public void saveAll(String conversationId, List<Message> messages) {
    if (messages == null || messages.isEmpty()) { deleteByConversationId(conversationId); return; }
    List<StoredMessage> stored = messages.stream().map(this::toStoredMessage).toList();
    redisTemplate.opsForValue().set(key(conversationId),
            objectMapper.writeValueAsString(stored), ttl);
}
```

### 2.4 一次多轮请求的完整链路

1. `POST /api/chat/session/ask` → `ChatSessionController.ask(@Valid ChatRequest)`
2. `AiChatService.chatInSession(conversationId, question)`
3. `normalizeConversationId`：为空则 `UUID.randomUUID().toString().replace("-", "")` 生成 32 位 ID；非空则校验 `^[A-Za-z0-9_-]{1,64}$`
4. `buildPrompt(question)` 组装 system/user/options
5. 挂载 `memoryAdvisor` 并传 `ChatMemory.CONVERSATION_ID -> cid`
6. Advisor 前置：`chatMemory.get(cid)` → `RedisChatMemoryRepository.findByConversationId` 读取历史，拼进 Prompt
7. 调模型得到回答
8. Advisor 后置：`chatMemory.add(cid, [user, assistant])` → `MessageWindowChatMemory` 按 `maxMessages` 裁剪 → `saveAll` 写 Redis 并重置 TTL
9. 返回 `ChatSessionResponse(conversationId, question, answer)`

### 2.5 滑动窗口与裁剪规则

- `maxMessages` 默认 20，是上限不是目标；超过时从最旧消息开始淘汰。
- 裁剪按**整轮**进行：从窗口里第一个 `UserMessage` 开始保留，避免留下没有对应问题的孤立回答；`SystemMessage` 始终保留。
- 窗口大小权衡：太小丢上下文，太大成本高、延迟高、稀释关键信息。
- 其他上下文控制策略（面试延伸）：Token 预算截断、老对话摘要压缩、关键信息长期记忆、历史 RAG 检索相关片段。

### 2.6 conversationId 生成、校验与前端保存

- 格式：`1~64` 位字母、数字、下划线、连字符：`^[A-Za-z0-9_-]{1,64}$`。
- 作用：会话隔离；拼进 Redis key 前必须白名单校验，防非法 key/超长 key/注入/垃圾数据。
- 安全延伸：生产应按登录用户派生或校验会话归属，防 IDOR 越权；`conversationId` 不能只信前端。
- 前端把会话 ID 存在 `localStorage` 的 `agent_chat_conversation_id`（`AgentSession.vue`、`AgentStream.vue`），刷新页面后自动恢复并调用历史接口。

### 2.7 历史查询与清空

```java
// 查询：只返回用户和助手消息
public List<ChatMessage> history(String conversationId) {
    String cid = validateConversationId(conversationId);
    return chatMemory.get(cid).stream()
            .filter(m -> m.getMessageType() == MessageType.USER
                    || m.getMessageType() == MessageType.ASSISTANT)
            .map(m -> new ChatMessage(m.getMessageType().name(), m.getText()))
            .toList();
}

public void clear(String conversationId) {
    chatMemory.clear(validateConversationId(conversationId));   // 内部 deleteByConversationId
}
```

- `GET /api/chat/session/history` 返回 `role` 是 `USER`/`ASSISTANT` 大写，前端 `getChatHistory` 统一转小写 `user`/`assistant`。
- `DELETE /api/chat/session/history` 返回 `ApiResponse.ok("会话已清空", null)`。
- 注意：历史数据来自记忆窗口，所以最多只返回窗口内的最近消息，并非全量历史。

### 2.8 面试追问

- **并发丢消息**：`MessageWindowChatMemory.add` 是读-改-写，两个请求同时读到旧列表后各自覆盖写回会丢消息。解决：会话级分布式锁（`SET NX PX` + Lua 解锁 / Redisson）、Redis List `RPUSH + LTRIM` 追加、同会话队列串行化、`WATCH` 乐观锁。
- **多实例**：记忆集中放 Redis，任意实例可读写，不需要粘滞会话；但并发锁必须分布式。
- **Redis 挂了**：设置连接/命令超时，捕获 `DataAccessException` 返回友好错误或显式降级为“无记忆”模式，不能静默写脏数据。
- **为什么 `conversationId` 必传**：Advisor 没有默认值；若兜底成 `"default"`，所有用户共享一个会话导致串话和信息泄露。

---

## 3. SSE 流式输出

### 3.1 事件协议：meta → delta → done / error

后端 `SseStreamService.stream(Flux<String> deltaFlux, String conversationId)` 封装：

| 事件名 | data（JSON） | 时机 |
| --- | --- | --- |
| `meta` | `{"conversationId":"..."}` | 连接建立后立即发送，前端拿到会话 ID（单轮为空串 `""`） |
| `delta` | `{"content":"增量文本"}` | 模型每产出一段文本发送一次 |
| `done` | `{"conversationId":"..."}` | 流正常结束 |
| `error` | `{"message":"生成失败：<根因>"}` | 上游异常或参数非法 |

```java
// 发送事件
emitter.send(SseEmitter.event()
        .name(eventName)
        .data(payload, MediaType.APPLICATION_JSON));
```

- Controller 上声明 `produces = MediaType.TEXT_EVENT_STREAM_VALUE`，返回 `SseEmitter`。
- 参数非法（如 `question` 为空）：`errorStream(message)` 用 `new SseEmitter(0L)` 发一条 `error` 后立刻 `complete()`。

### 3.2 后端关键实现（`SseStreamService`）

- **连接超时**：`EMITTER_TIMEOUT_MS = Duration.ofMinutes(5)`。`SseEmitter` 默认 30 秒，对 LLM 太短。
- **上游超时**：`AiChatService` 中 `.timeout(properties.getStreamTimeout())`，默认 120 秒无新数据即超时，转成 `error` 事件。
- **心跳**：`ScheduledExecutorService`（单线程、守护线程 `sse-heartbeat`，`@PreDestroy` 中 `shutdownNow`）每 15 秒发一条 SSE 注释 `SseEmitter.event().comment("ping")`，防止代理/网关因空闲断开；注释行不会触发前端事件。
- **连接清理**：`AtomicBoolean closed` + CAS 保证只清理一次；`cleanup` 取消心跳 `ScheduledFuture` 并 `dispose()` 上游 `Flux` 订阅（客户端断开后不再继续消耗模型 Token）。
  - `emitter.onCompletion(cleanup)`
  - `emitter.onTimeout(() -> { cleanup.run(); emitter.complete(); })`
  - `emitter.onError(e -> cleanup.run())`
  - 发送 `delta` 失败（`IOException`/`IllegalStateException`）也触发 `cleanup`
- **异常收尾**：发送 `error` 事件后 `cleanup` + `emitter.complete()`，**正常关闭连接**，避免浏览器 `EventSource` 自动重连。
- **竞态处理**：`subscriptionRef.set(subscription)` 后再检查一次 `closed`，若已关闭立即 `dispose()`，防止清理发生时订阅尚未赋值导致泄漏。
- **根因提取**：`rootMessage(error)` 沿 `getCause()` 走到最底层，避免把包装异常直接丢给前端。

### 3.3 前端 SSE 处理（`sqlbot/src/views/agent/AgentStream.vue`）

- `EventSource` 只支持 GET，所以问题与会话 ID 放查询串：`buildAgentStreamUrl` / `buildAgentSessionStreamUrl` 用 `URLSearchParams` 拼接 `${config.API_BASE || ''}/api/chat/...`。
- 事件监听：

```js
const es = new EventSource(url)
es.addEventListener('meta', e => { /* 多轮模式保存 conversationId */ })
es.addEventListener('delta', e => {
  const data = JSON.parse(e.data)
  if (data.content) messages.value[assistantIndex].content += data.content
})
es.addEventListener('done', e => { /* 保存 cid，空回答兜底“（无回答内容）”，finish() */ })
es.addEventListener('error', e => {
  // 区分“后端主动发的 error 事件（有 data）”与“EventSource 原生网络错误（无 data）”
  const raw = e?.data
  if (typeof raw === 'string' && raw) {
    streamError.value = JSON.parse(raw).message || '生成失败，请稍后重试'
  } else {
    streamError.value = '连接已断开或服务不可用'
  }
  // 若还没收到内容，删除占位的空 assistant 气泡
  finish()
})
```

- `finish()` 用 `finished` 标志防重入：`loading=false` 且 `closeStream()`（`eventSource.close(); eventSource = null`）。
- 组件卸载 `onBeforeUnmount(() => closeStream())`；切换模式、清空会话时也会 `closeStream()`。
- 发送前先插入一条空的 assistant 占位消息，`delta` 追加到 `messages.value[assistantIndex].content`；`nextTick` 后滚动到底部。
- 支持“多轮流式 / 单轮流式”切换：多轮走 `/api/chat/session/stream` 并恢复历史，单轮走 `/api/chat/stream` 不保存会话。
- **关键坑**：`error` 是 SSE 保留事件名，后端自定义的 `error` 事件与 `EventSource` 原生网络错误会进同一个监听器，用 `event.data` 是否存在来区分。

### 3.4 nginx / 部署配置

`sqlbot/nginx.conf`：

```nginx
location /api/ {
    proxy_pass http://excel-backend:8088;
    proxy_http_version 1.1;
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_buffering off;          # SSE 不被 nginx 缓冲，逐块下发
    proxy_read_timeout 300s;      # 长连接读超时放宽
}
```

- `proxy_buffering off`：不缓冲上游响应，SSE 才能实时到达浏览器。
- `proxy_read_timeout 300s`：与后端 5 分钟 Emitter 超时匹配，避免 nginx 提前 504。
- 前端 `sqlbot-web` 与后端 `excel-backend` 必须在同一 Docker 网络 `excel-net`，nginx 才能通过容器名解析后端。
- 开发环境 `vite.config.js` 配置了 `/api` 代理到 `http://localhost:8088`；但默认 `config.API_BASE = 'http://localhost:8088'`，请求实际直连后端，需走同源代理时把 `VITE_API_BASE` 置空。

### 3.5 面试追问

- **为什么用 SseEmitter 而不是 WebSocket**：SSE 是单向服务端推送、基于 HTTP 文本协议，实现简单、自动带 EventSource 重连、适合 LLM 逐字输出；WebSocket 双向、协议更重。
- **SseEmitter 默认超时**：常见踩坑是默认 30 秒导致长回答中断，需显式设置（本项目 5 分钟）+ 心跳 + 前端重试。
- **断流后后端要不要保存助手消息**：流式多轮由 `MessageChatMemoryAdvisor` 在流完成时保存完整回答；生产应确保异常中断不保存半截回答、并做消息去重。
- **浏览器自动重连**：服务端异常后主动 `complete()` 正常结束响应，且前端在 `error` 回调里 `close()`，双重避免重连风暴；若需要断线续传，应携带 `Last-Event-ID` 支持。

---

## 4. 结构化输出

### 4.1 三种方式（`AiChatService`）

**方式 1：`ChatClient.entity(Class)`**

```java
public PersonInfo extractPerson(String question) {
    return chatClient.prompt()
            .system("""
                你是信息抽取助手，只根据用户提供的文本抽取信息。
                规则：
                1. 只返回符合要求的 JSON；
                2. 无法判断的字段返回 null，不要编造；
                3. 年龄必须是数字，爱好是字符串数组。
                """)
            .user(question)
            .call()
            .entity(PersonInfo.class);
}
```

**方式 2：`ParameterizedTypeReference<List<...>>` 保留泛型**

```java
public List<PersonInfo> extractPersons(String question) {
    return chatClient.prompt()
            .system("你是信息抽取助手，请从文本中抽取所有人物信息，返回 JSON 数组。无法判断的字段返回 null，不要编造。")
            .user(question)
            .call()
            .entity(new ParameterizedTypeReference<List<PersonInfo>>() {});
}
```

**方式 3：手动 `BeanOutputConverter`（理解原理）**

```java
public PersonInfo extractPersonWithConverter(String question) {
    BeanOutputConverter<PersonInfo> converter = new BeanOutputConverter<>(PersonInfo.class);
    String raw = chatClient.prompt()
            .system(s -> s.text("""
                你是信息抽取助手。只输出 JSON，不要 Markdown 代码块，不要解释。
                请严格按以下格式说明输出：
                {format}
                """).param("format", converter.getFormat()))
            .user(question)
            .call()
            .content();
    try {
        return converter.convert(raw);
    } catch (Exception e) {
        throw new IllegalArgumentException("模型返回内容无法解析为结构化数据，请重试");
    }
}
```

### 4.2 目标类型 `PersonInfo`

```java
public record PersonInfo(
        String name,
        Integer age,
        String city,
        List<String> hobbies
) {
}
```

- `record` 的字段名就是模型要输出的 JSON key（`name`/`age`/`city`/`hobbies`）。
- 用包装类型 `Integer` 而不是 `int`，模型无法判断时可以返回 `null`，避免反序列化默认成 `0`。
- 对应前端 `AgentStructured.vue` 三种模式：单个人物、多个人物、手动 Converter。

### 4.3 格式约束原理

- `BeanOutputConverter`（底层 `JsonSchema` 相关转换器）根据目标 Java 类型生成 **JSON Schema + 格式说明**：
  - `getFormat()` 返回格式指令文本（包含 JSON Schema 约束）；
  - `.entity(...)` 时 Spring AI 自动把这段格式指令追加到 Prompt，然后调用模型，最后把返回文本反序列化为目标对象。
  - 所以模型“看到”了字段名、类型、是否必需等约束，输出更稳定。
- 手动方式只是把 `.entity()` 内部做的两件事拆开：自己拼 `{format}`、自己 `convert(raw)`，方便理解原理。
- 注意 `SseStreamService` 的 `{format}` 参数注入方式和 Prompt 模板变量渲染机制一致（`StringTemplate` + `.param`）。

### 4.4 泛型擦除问题

- Java 运行期 `List<PersonInfo>` 的泛型信息会被擦除，如果直接写 `.entity(List.class)` 或 `new ParameterizedTypeReference<List>() {}`，拿不到 `PersonInfo` 结构，结果会变成 `List<LinkedHashMap>`。
- `new ParameterizedTypeReference<List<PersonInfo>>() {}` 创建了一个**匿名子类**，字节码的泛型签名里保留了 `List<PersonInfo>`，Spring 通过 `getGenericSuperclass()` 读取到完整类型，Jackson 据此反序列化为 `List<PersonInfo>`。
- 同类用法在 Spring 的 `RestTemplate.exchange` / `WebClient` 中也很常见。

### 4.5 失败兜底与校验

- **Prompt 约束**：system 提示里明确“只输出 JSON、不要 Markdown 代码块、不要解释、无法判断返回 null、不要编造”，并给出字段类型规则。
- **转换兜底**：手动方式捕获 `convert` 异常，抛出可读的 `IllegalArgumentException("模型返回内容无法解析为结构化数据，请重试")`，由 `ChatExceptionHandler` 转成 `ApiResponse.fail(...)`。
- **`entity()` 失败**：解析异常会冒泡到统一异常处理返回 `success=false`；生产可在调用侧 catch 后重试一次或降级为原始文本。
- **结果校验**：本示例未做业务级 Bean Validation；生产建议对转换结果做非空/范围校验（可给 `PersonInfo` 加校验注解并结合 `Validator`），仍然不合法时重试或提示用户补充信息。
- **成本与稳定性**：结构化抽取建议低 temperature（0~0.2），并在 Prompt 中给 1 个字段示例；模型不支持严格 JSON Schema 时，优先用 `BeanOutputConverter` + 手动清洗代码块围栏。

---

## 5. Prompt 工程

### 5.1 角色与模板变量

`AiChatService.buildPrompt`：

```java
chatClient.prompt()
        .system(s -> s.text(properties.getSystemPrompt())
                .param("role", properties.getRole())
                .param("style", properties.getStyle()))
        .user(u -> u.text(properties.getUserTemplate())
                .param("question", question))
        .options(ChatOptions.builder()
                .temperature(properties.getTemperature())
                .build());
```

- `system`：设定模型身份、规则、输出格式，优先级最高；`user`：本轮用户输入。
- 模板变量：`{role}`、`{style}` 在 system 模板里由 `.param` 填充；`{question}` 在 user 模板里填充；结构化手动模式还有 `{format}`。
- 变量值由 Spring AI 的 `StringTemplate` 渲染，**不要用字符串拼接拼 Prompt**，避免注入和可维护性问题。

### 5.2 `AiChatProperties` 默认值全表

```java
@Data @Component @RefreshScope
@ConfigurationProperties(prefix = "app.ai")
public class AiChatProperties { ... }
```

| 配置项 | 默认值 | 说明 |
| --- | --- | --- |
| `app.ai.system-prompt` | `你是{role}，{style}。回答控制在 100 字以内。` | 系统提示词模板 |
| `app.ai.role` | `简洁的中文助手` | 填充 `{role}` |
| `app.ai.style` | `语气友好、条理清晰` | 填充 `{style}` |
| `app.ai.user-template` | `{question}` | 用户提示词模板 |
| `app.ai.temperature` | `0.3` | 采样温度 0~1 |
| `app.ai.memory.max-messages` | `20` | 滑动窗口条数 |
| `app.ai.memory.ttl` | `7d`（`Duration.ofDays(7)`） | Redis 记忆过期时间 |
| `app.ai.stream-timeout` | `120s` | 流式无新数据超时 |
| `app.ai.retry.max-attempts` | `3` | 最大尝试次数（含首次） |
| `app.ai.retry.backoff-millis` | `500` | 首次退避毫秒，之后翻倍 |
| `app.ai.rate-limit.enabled` | `true` | 是否开启限流 |
| `app.ai.rate-limit.limit` | `20` | 窗口内最大请求数 |
| `app.ai.rate-limit.window` | `1m` | 限流时间窗口 |

### 5.3 Nacos 动态配置 `app.ai.*`

在 Nacos 控制台编辑 `excel-backend.yaml`（group `DEFAULT_GROUP`），示例：

```yaml
app:
  ai:
    system-prompt: "你是{role}，{style}。回答控制在 100 字以内。"
    role: "资深 Java 面试官"
    style: "先给结论再给要点"
    user-template: "{question}"
    temperature: 0.2
    memory:
      max-messages: 20
      ttl: 7d
    stream-timeout: 120s
    retry:
      max-attempts: 3
      backoff-millis: 500
    rate-limit:
      enabled: true
      limit: 20
      window: 1m
```

### 5.4 为什么能动态刷新（ChatClient 不在启动时固化 Prompt）

- `AiChatConfig.chatClient` 只做 `builder.build()`，**不调用 `defaultSystem(...)`、不设置固定温度**。
- 每次请求都在 `buildPrompt()` 里现读 `properties.getSystemPrompt()` / `getRole()` / `getStyle()` / `getUserTemplate()` / `getTemperature()`。
- `AiChatProperties` 上有 `@RefreshScope`：Nacos 配置变更 → 客户端长轮询感知 → 触发 Spring Cloud `RefreshEvent` → 该 Bean 被销毁并在下次访问时重新绑定最新配置（注入到 `AiChatService` 的是代理对象，每次方法调用都会解析到最新目标）。
- 如果启动时就把 system prompt 写进 `defaultSystem`，即使 Nacos 刷新了配置，已构建的 `ChatClient` 仍然用旧提示词，必须重启才生效。
- 追问：为什么不用 `@Value`？`@ConfigurationProperties` 适合一组结构化配置、类型安全（如 `Duration`）、支持嵌套对象；`@RefreshScope` 让整组配置一起刷新。

### 5.5 temperature 取值建议

| 场景 | 建议值 | 原因 |
| --- | --- | --- |
| 信息抽取 / 结构化输出 / 分类 | 0.0 ~ 0.2 | 稳定、可复现，减少编造 |
| 事实问答 / 客服 / 知识库问答 | 0.2 ~ 0.4 | 本项目默认 0.3，兼顾自然与稳定 |
| 通用对话 / 文案润色 | 0.5 ~ 0.7 | 更有表达变化 |
| 创意写作 / 头脑风暴 | 0.8 ~ 1.0 | 发散度高，但事实性下降 |

- 温度越低输出越确定、越保守；越高越发散，但更容易跑题/幻觉。
- 不同厂商范围可能不同（OpenAI 兼容接口通常 0~2），改配置时以模型文档为准。
- 动态调整示例：把 `app.ai.temperature` 从 0.3 改为 0.1，无需重启，下一次请求即生效。

### 5.6 模板大括号注意事项

- 本项目 Prompt 模板用 `{role}`、`{style}`、`{question}`、`{format}` 占位，由 Spring AI 的 `StringTemplate`（ST4 风格，`{` `}` 为分隔符）渲染。
- 如果在 Nacos 的 `app.ai.system-prompt` 里写 JSON 示例（如 `{"name": ""}`），花括号会被当作模板表达式导致渲染失败或变量缺失。
- 处理方式：
  1. 用 `.param("format", converter.getFormat())` 把含花括号的 JSON Schema 作为变量值传入（本项目手动 Converter 的做法）；
  2. 对字面量花括号转义（如 `\{`、`\}`），或改用尖括号分隔符/关闭模板渲染；
  3. 不要把用户输入直接拼进模板字符串，始终通过 `.param` 传参。
- 另一个坑：配置成空内容/只剩注释的 YAML 刷新时，Spring Cloud 不会移除旧属性源，可能仍显示旧值（README 已记录），保留至少一个有效键或重启。

---

## 6. 工程治理

### 6.1 超时与指数退避重试

**超时**

- 流式：`AiChatService` 中 `.timeout(properties.getStreamTimeout())`，默认 120s，超过无新数据即超时并转 `error` 事件。
- SSE 连接：`SseEmitter(5 分钟)`；nginx `proxy_read_timeout 300s`。
- 前端 axios：`config.timeout = 30000`。

**重试**（`AiChatService.executeWithRetry`，仅用于阻塞调用 `chat` / `chatInSession`；流式只做 timeout，不做重试）

```java
private boolean isRetryable(Throwable error) {
    Throwable current = error;
    while (current != null) {
        if (current instanceof ResourceAccessException
                || current instanceof java.net.SocketTimeoutException
                || current instanceof java.net.ConnectException) return true;
        if (current instanceof RestClientResponseException rce) {
            int status = rce.getStatusCode().value();
            if (status == 429 || status >= 500) return true;
        }
        String msg = current.getMessage();
        if (msg != null && (msg.contains("429") || msg.contains("timeout")
                || msg.contains("Too Many Requests"))) return true;
        current = current.getCause();
    }
    return false;
}
```

```java
for (int attempt = 1; attempt <= maxAttempts; attempt++) {
    try { return action.get(); }
    catch (RuntimeException e) {
        if (attempt >= maxAttempts || !isRetryable(e)) { log.warn("[AI_RETRY] ..."); throw e; }
        log.warn("[AI_RETRY] scene={} attempt={}/{} 失败，{}ms 后重试 ...", ...);
        Thread.sleep(backoff);
        backoff = backoff * 2;   // 指数退避：500 → 1000 → 2000
    }
}
```

- 可重试：网络异常、Socket/连接超时、429、5xx。
- 不可重试：参数错误、400/401/403/404 等 4xx（除 429）。
- 默认 `maxAttempts=3`、`backoffMillis=500`，由 `app.ai.retry.*` 动态配置。
- 中断处理：`InterruptedException` 时恢复中断标记 `Thread.currentThread().interrupt()` 并抛出。
- 生产延伸：加**抖动（jitter）**避免重试风暴；写操作需幂等键；结合 Resilience4j / Spring Retry + 熔断。

### 6.2 Token 用量统计

**读取位置**：`ChatResponse.getMetadata().getUsage()`（`org.springframework.ai.chat.metadata.Usage`）。

**核心字段**：`Usage.getPromptTokens()`、`getCompletionTokens()`、`getTotalTokens()`。代码用 `toLong(Object)` 兼容不同版本返回 `Integer`/`Long`。

**`TokenUsageTracker`（内存版，`@Component`）**

- 字段：`AtomicLong requests / promptTokens / completionTokens / totalTokens`，`ConcurrentHashMap<String, AtomicLong> sceneTotals`。
- `record(scene, usage)`：`total == 0` 时用 `prompt + completion` 兜底；打印 `[AI_USAGE] scene=... promptTokens=... completionTokens=... totalTokens=...`。
- `snapshot()` 返回：

```json
{
  "requests": 0,
  "promptTokens": 0,
  "completionTokens": 0,
  "totalTokens": 0,
  "sceneTotalTokens": { "chat": 0, "session": 0, "stream": 0, "session-stream": 0 }
}
```

- 场景值：`chat`（单轮）、`session`（多轮）、`stream`（单轮流式）、`session-stream`（多轮流式）。
- 接口：`GET /api/chat/usage`。
- 流式统计 `recordUsageIfPresent`：只有 chunk 带有 `usage` 且 `totalTokens > 0` 才记录，避免每个 chunk 重复计数；若厂商不在流式 chunk 返回 usage，则不会统计（需要开启对应参数，如 OpenAI 兼容接口的 `stream_options.include_usage`）。
- 结构化三接口目前只返回数据、未调用 `usageTracker.record`（前端 `usage` 页的 `structured` 标签是预留映射），面试时如被问到应如实说明“可补充”。
- 局限：内存版重启清零、多实例不共享；生产可换 Micrometer + Prometheus、Redis 累计或落库，并按用户/会话维度打点。

### 6.3 日志与 traceId / MDC

`config/RequestLogFilter`（`@Order(Ordered.HIGHEST_PRECEDENCE)`，`OncePerRequestFilter`）：

```java
String traceId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
MDC.put("traceId", traceId);
long start = System.currentTimeMillis();
try {
    chain.doFilter(request, response);
} finally {
    log.info("[HTTP] traceId={} {} {} status={} cost={}ms",
            traceId, request.getMethod(), request.getRequestURI(),
            response.getStatus(), System.currentTimeMillis() - start);
    MDC.remove("traceId");
}
```

- 每个 HTTP 请求生成 16 位 traceId 放入 MDC，`finally` 中打印耗时/状态码并 `remove`（避免线程池复用串号）。
- 业务日志标识：`[HTTP]`、`[AI_CALL] scene=... cost=...ms`、`[AI_RETRY] ...`、`[AI_USAGE] ...`。
- `logback-spring.xml`：按 `springProfile`（dev/test/prod）配置 root 级别与 appender；使用 `AsyncAppender`（`neverBlock=true`，ERROR 不丢弃）避免阻塞业务线程；滚动日志 `maxFileSize=10MB`、`maxHistory=1`、`totalSizeCap=500MB`。
- 说明与改进：`traceId` 已写入 MDC，但当前 `CONSOLE_LOG_PATTERN` / `FILE_LOG_PATTERN` 未包含 `%X{traceId}`，业务日志每行尚未自动带 traceId；若要全链路透传，在 pattern 中加 `%X{traceId}`，并把前端传入的请求 ID / 网关 traceId 优先复用。

### 6.4 限流（内存滑动窗口）

`config/ChatRateLimitFilter`（`@Order(Ordered.HIGHEST_PRECEDENCE + 1)`）：

- `shouldNotFilter`：只拦截路径以 `/api/chat` 开头的请求（包括 `/api/chat/session/**`、`/api/chat/structured/**`、`/api/chat/usage`）。
- 配置：`app.ai.rate-limit.enabled=true`、`limit=20`、`window=1m`。
- key：优先取 `X-Forwarded-For` 第一个 IP（`forwarded.split(",")[0].trim()`），否则 `request.getRemoteAddr()`。
- 数据结构：`ConcurrentHashMap<String, Deque<Long>> windows`，每个 Deque 用 `synchronized (timestamps)` 保护：
  1. 弹出 `now - peekFirst() >= windowMs` 的过期时间戳；
  2. `size() >= limit` → 返回 HTTP **429**，JSON 体 `ApiResponse.fail("请求过于频繁，请稍后再试")`；
  3. 否则 `addLast(now)` 放行。
- 这是**滑动窗口**（记录窗口内每个请求时间戳），比固定窗口更平滑，不会在窗口边界瞬间放行 2 倍流量。
- 局限与生产方案：
  - 内存版仅单实例有效、重启清零，`windows` map 没有淘汰过期 key 的逻辑（长期运行可能积累 key）；
  - 生产用 Redis ZSET（`ZADD` + `ZREMRANGEBYSCORE` + `Z CARD`，配 Lua 保证原子）或网关层限流（Spring Cloud Gateway `RequestRateLimiter` + Redis）；
  - 后端 8088 直接暴露时 `X-Forwarded-For` 可伪造，应只信任网关/nginx 转发并清洗头；nginx 已配置 `X-Forwarded-For $proxy_add_x_forwarded_for`。
  - 可扩展按用户维度（登录态）而非仅 IP。

### 6.5 API Key 环境变量化

- 仓库中**没有**任何明文 API Key；模型配置放 Nacos（`excel-backend.yaml` 的 `spring.ai.openai.*`），或通过环境变量注入。
- Spring Boot relaxed binding：`spring.ai.openai.api-key` 对应环境变量 `SPRING_AI_OPENAI_API_KEY`；`base-url` 对应 `SPRING_AI_OPENAI_BASE_URL`。
- Nacos 中可用占位符引用环境变量：`api-key: ${OPENAI_API_KEY}`，容器启动通过 `-e OPENAI_API_KEY=...` 或 `--env-file` / Docker secret 注入，密钥不打进镜像、不进 git。
- `.gitignore` 排除运行时日志等；发布前检查 `git status`，避免把密钥或临时配置打进 jar/镜像。
- 生产建议：按环境拆分 key、定期轮换、最小权限、监控异常调用；泄露后立即在平台吊销。

### 6.6 其他治理点

- Nacos 注册与配置：`spring.application.name=excel-backend`、`spring.config.import: nacos:excel-backend.yaml`；`nacos-client` 固定 2.5.1 以兼容 Nacos 2.2.0 服务端（SCA 2025 默认 3.0.3 会导致读取 2.x 服务端配置为空）。
- Docker 部署：后端镜像 `excel-toolkit:1.0`（`eclipse-temurin:21-jdk`），容器 `excel-backend`，`--network excel-net`，`-p 8088:8088`，`-e NACOS_ADDR=nacos:8848`、`-e SPRING_DATA_REDIS_HOST=redis`、`-e SPRING_DATA_REDIS_PORT=6379`。
- 登录鉴权：当前聊天接口没有接入登录鉴权（`@CrossOrigin("*")`），面试中可作为“下一步生产化”说明（网关鉴权、按用户限流、会话归属校验）。

---

## 7. 前端配套（`E:\AI\sqlbot`）

### 7.1 技术栈与目录

- Vue `^3.2.13` + Vite `^5.0.0` + `@vitejs/plugin-vue` + Pinia `^2.1.7` + Vue Router `^4.6.3` + Axios `^1.13.2`。
- 入口 `src/main.js`：`createApp(App).use(createPinia()).use(router).mount('#app')`。
- 关键目录：

```
sqlbot/src/
├── api/agent.js              # Agent 相关接口与 SSE URL 构造函数
├── composables/useAsyncData.js  # 异步状态封装 data/loading/error/execute/reset
├── utils/request.js          # Axios 封装（拦截器、上传下载）
├── config/index.js           # API_BASE、各导出/导入端点、timeout
├── layouts/AgentLayout.vue   # Agent 模块侧边栏布局（7 个菜单）
├── layouts/MainLayout.vue    # 原有 Excel 工具布局
├── router/index.js           # 路由（/agent 子路由 + 登录守卫）
├── stores/auth.js            # Pinia 登录态（isLoggedIn/authenticated/login/logout）
└── views/agent/
    ├── AgentConfig.vue       # Nacos 配置展示 + 刷新
    ├── AgentQuery.vue        # 数据查询（POST /api/agent/query，后端未实现时友好提示 404）
    ├── AgentChat.vue         # 单轮问答
    ├── AgentSession.vue      # 多轮问答（历史恢复、清空）
    ├── AgentStream.vue       # 单轮/多轮流式（EventSource）
    ├── AgentStructured.vue   # 结构化抽取（3 种模式）
    └── AgentUsage.vue        # Token 用量（10 秒自动刷新）
```

### 7.2 `request.js` 拦截器

- `axios.create({ baseURL: config.API_BASE, timeout: config.timeout, headers: {'Content-Type':'application/json'} })`。
- 请求拦截器：从 `localStorage.getItem('authToken')` 取 token，存在则加 `Authorization: Bearer <token>`；打印请求日志。
- 响应拦截器：
  - 成功：`response.config.responseType === 'blob'` 时返回完整 `response`（下载需要 headers）；否则直接返回 `response.data`（去掉 axios 包装，所以业务代码拿到的就是 `ApiResponse`）。
  - 失败：调用 `handleError(error)` 按 `error.response.status` 分别记录 401/403/404/500，区分网络错误（`error.request`）与配置错误，然后 `Promise.reject(error)`。
- 方法：`get/post/put/delete/patch/upload/download/export`，单例导出 `export const request = new Request()`。
- 注意：拦截器不会因为 `success=false` 抛错，业务失败由 `api/agent.js` 里的 `ensureSuccess` 判断。

### 7.3 `api/agent.js`

统一写法：`ensureSuccess(res)` 校验返回对象并检查 `res.success === false`，失败抛 `Error(res.message)`；各接口：

| 函数 | 请求 | 返回 |
| --- | --- | --- |
| `askAgent(question)` | `POST /api/chat/ask` | `{question, answer}` |
| `askAgentInSession(question, conversationId)` | `POST /api/chat/session/ask` | `{conversationId, question, answer}` |
| `getChatHistory(conversationId)` | `GET /api/chat/session/history` | `[{role:'user'|'assistant', content}]`（role 转小写） |
| `clearChatHistory(conversationId)` | `DELETE /api/chat/session/history` | `true` |
| `buildAgentSessionStreamUrl(question, cid)` | 拼接 `${API_BASE || ''}/api/chat/session/stream?...` | SSE URL |
| `buildAgentStreamUrl(question)` | 拼接 `${API_BASE || ''}/api/chat/stream?...` | SSE URL |
| `extractPerson(question)` | `POST /api/chat/structured/person` | `PersonInfo` |
| `extractPersons(question)` | `POST /api/chat/structured/persons` | `PersonInfo[]` |
| `extractPersonManual(question)` | `POST /api/chat/structured/person/manual` | `PersonInfo` |
| `getChatUsage()` | `GET /api/chat/usage` | `{requests, promptTokens, completionTokens, totalTokens, sceneTotalTokens}` |
| `getNacosConfig()` | `GET /api/nacos-config/get` | `{appName, version, featureSwitch, dataId, group, message}`（兼容新旧结构） |

`config.API_BASE` 的关键点：

```js
// config/index.js：用 ?? 而不是 ||，否则生产空字符串会被回退成 localhost:8088
API_BASE: import.meta.env.VITE_API_BASE ?? 'http://localhost:8088',
```

- 开发（`npm run dev`）：未设置 `VITE_API_BASE` → 默认 `http://localhost:8088` 直连后端。
- 生产（`npm run build`）：`.env.production` 中 `VITE_API_BASE=` 为空串 → `API_BASE` 为 `''` → 请求走同源 `/api/...`，由 nginx 反代。
- `VITE_*` 是**构建时**注入，改完必须重新 `npm run build`。

### 7.4 `useAsyncData` composable

```js
export function useAsyncData(fetcher, options = {}) {
  const { initialData = null, immediate = false } = options
  const data = ref(initialData)
  const loading = ref(false)
  const error = ref('')
  let requestId = 0   // 请求序号：防止旧请求晚返回覆盖新结果

  async function execute(...args) {
    const currentId = ++requestId
    loading.value = true
    error.value = ''
    try {
      const result = await fetcher(...args)
      if (currentId !== requestId) return undefined
      data.value = result
      return result
    } catch (err) {
      if (currentId !== requestId) return undefined
      error.value = normalizeError(err)
      return undefined
    } finally {
      if (currentId === requestId) loading.value = false
    }
  }

  function reset() { requestId += 1; data.value = initialData; loading.value = false; error.value = '' }

  if (immediate) execute()
  return { data, loading, error, execute, reset }
}
```

- `normalizeError`：统一把 axios 错误转为中文提示（HTTP 状态 + 后端 message / 超时 `ECONNABORTED` / 无法连接 / 其他）。
- 防竞态：`requestId` 递增，只有最新请求的结果/错误/loading 才生效；`reset()` 也会递增让进行中的旧请求失效。
- 用法（`AgentChat.vue`）：`const { loading, error, execute: executeAsk } = useAsyncData(askAgent)`；调用 `const res = await executeAsk(text)`，失败返回 `undefined`，错误信息在 `error.value`。
- `AgentSession.vue` 分别对 `askAgentInSession`、`getChatHistory`、`clearChatHistory` 建了三个实例，并用 `computed(() => askError.value || historyError.value || clearError.value)` 合并错误。
- 面试点：为什么不用每个页面手写 `loading/error/try/catch`？复用逻辑、统一错误文案、处理竞态；Vue 3 Composition API 让逻辑按功能聚合。

### 7.5 `ref` / `computed` 速记

- `ref(x)`：把值包成响应式对象，脚本里读写用 `.value`，模板里自动解包。
- `reactive(obj)`：对象响应式（项目里 Agent 页面主要用 `ref`，数组/对象整体替换更直观）。
- `computed(() => ...)`：**带缓存的派生状态**，只有依赖的响应式数据变化才重新计算；模板里自动解包；不要在里面做异步/副作用。
- 项目实例：
  - `AgentSession.vue`：`error = computed(() => askError.value || historyError.value || clearError.value)`；
  - `AgentStructured.vue`：`currentMode`、`hasResult`、`resultList`；
  - `AgentUsage.vue`：`sceneList` 对 `sceneTotalTokens` 排序并算占比；
  - `AgentConfig.vue`：`config`、`appName`、`version`、`featureSwitch`、`dataId`、`group` 都是 `computed`（兼容新旧返回结构）；
  - `AgentLayout.vue`：`currentTitle = computed(() => route.meta?.title || titleMap[route.name] || 'Agent')`。
- 坑：`const { count } = reactiveObj` 解构会丢响应性；`computed` 返回对象后直接改其属性不会触发依赖更新；依赖不是响应式（如普通变量、`Date.now()`）时 `computed` 不会重算；`v-for` 列表项用 `index` 作 key 在插入/删除时可能复用错节点（`AgentSession`/`AgentStream` 用自增 `id` 作 key）。

### 7.6 路由与菜单

`router/index.js`：

```js
{
  path: '/agent',
  component: () => import('@/layouts/AgentLayout.vue'),
  redirect: '/agent/config',
  children: [
    { path: 'config',     name: 'AgentConfig',     component: ..., meta: { title: 'Nacos 配置' } },
    { path: 'query',      name: 'AgentQuery',      component: ..., meta: { title: '数据查询' } },
    { path: 'chat',       name: 'AgentChat',       component: ..., meta: { title: '智能问答' } },
    { path: 'session',    name: 'AgentSession',    component: ..., meta: { title: '多轮对话' } },
    { path: 'stream',     name: 'AgentStream',     component: ..., meta: { title: '流式对话' } },
    { path: 'structured', name: 'AgentStructured', component: ..., meta: { title: '结构化输出' } },
    { path: 'usage',      name: 'AgentUsage',      component: ..., meta: { title: '用量统计' } }
  ]
}
```

- 路由懒加载 `() => import(...)`；`createWebHistory()`，nginx 用 `try_files $uri $uri/ /index.html` 兜底刷新 404。
- 全局守卫 `router.beforeEach`：`meta.public` 放行（登录页），否则检查 Pinia `useAuthStore().authenticated`，未登录跳 `Login`。
- 菜单在 `AgentLayout.vue` 侧边栏 `router-link` 定义，含折叠（`isCollapsed`）、移动端抽屉（`isMobileOpen` + 遮罩 + 路由变化自动关闭 + Esc 关闭）、当前页标题 `computed`。
- 原有 Excel 工具页面在 `MainLayout.vue` 下；Portal 入口页 `/portal`，根路径重定向到 `/portal`。

### 7.7 Agent 页面职责一览

| 页面 | 接口/技术点 | 记忆点 |
| --- | --- | --- |
| `AgentConfig.vue` | `GET /api/nacos-config/get` | `computed` 兼容新旧字段；刷新按钮；错误重试；展示 dataId/group |
| `AgentQuery.vue` | `POST /api/agent/query`（`config.agent.endpoints.query`） | 后端暂未实现该接口，404 时给出明确提示；结果归一化（answer/columns/rows，兼容多种包装） |
| `AgentChat.vue` | `POST /api/chat/ask` | 单轮消息列表、`useAsyncData`、输入框 Enter 发送 / Shift+Enter 换行、失败重试（不重复追加用户消息） |
| `AgentSession.vue` | `askAgentInSession` / `getChatHistory` / `clearChatHistory` | 三个 `useAsyncData`；`localStorage` 保存 `conversationId`；`onMounted` 恢复历史；清空后重置状态 |
| `AgentStream.vue` | `EventSource` + 单轮/多轮 URL | 逐字追加 delta；meta/done 保存会话 ID；区分 error 事件与网络错误；卸载关闭连接；模式切换/清空关闭连接 |
| `AgentStructured.vue` | 三个 structured 接口 | 模式 tabs、`currentMode`/`resultList` computed、原始 JSON 折叠展示、填入示例/清空/重试 |
| `AgentUsage.vue` | `GET /api/chat/usage` | 四项指标 + 各场景占比表；`onMounted` 首次加载并 `setInterval` 每 10 秒刷新；`onBeforeUnmount` 清理定时器 |

### 7.8 SSE 前端处理要点（再次强调）

1. `EventSource` 只能发 GET，不能自定义请求头，也不能带请求体 → 参数拼查询串。
2. `meta` 事件在正文前到达，多轮模式用它保存后端生成的 `conversationId`；`done` 也带一次做兜底。
3. `delta` 只是增量片段，前端要往同一条 assistant 消息上累加，而不是新建气泡。
4. `error` 事件双来源：后端 `event: error` + `data: {...}` vs 浏览器网络断开（无 `data`）；分别提示“生成失败：…”与“连接已断开或服务不可用”。
5. 收到 `done`/`error` 后调用 `finish()` 关闭 `EventSource` 并复位 `loading`，避免自动重连；页面卸载、切模式、清空会话也必须 `close()`。
6. 若空回答，`done` 时兜底显示“（无回答内容）”；若 `error` 时还没收到内容，移除占位的空 assistant 气泡。

### 7.9 构建与 Docker 部署

**前端（`sqlbot`）**

```powershell
cd E:\AI\sqlbot
npm run build                       # 产出 dist/
docker build -t sqlbot-web:1.0 .    # Dockerfile: nginx:1.27-alpine + COPY dist + nginx.conf
docker rm -f sqlbot-web
docker run -d --name sqlbot-web --network excel-net -p 9090:80 --restart unless-stopped sqlbot-web:1.0
```

- 访问 `http://localhost:9090/portal`，账号 `admin` / `password`。
- 镜像只拷贝宿主机 `dist`，**不在容器里构建**，所以顺序必须是 `npm run build` → `docker build` → 重建容器；只 `docker restart` 不会换镜像。
- `.env.production` 中 `VITE_API_BASE=` 为空 → 同源 `/api` → nginx `proxy_pass http://excel-backend:8088`。
- 子路由刷新 404 由 `try_files` 回退 `index.html` 解决。

**后端（`excel-toolkit`）**

```powershell
cd E:\AI\excel-toolkit
mvn -DskipTests clean package       # 产出 target/excel-toolkit.jar
docker build -t excel-toolkit:1.0 .
docker rm -f excel-backend
docker run -d --name excel-backend --network excel-net -p 8088:8088 `
  -e NACOS_ADDR=nacos:8848 -e SPRING_DATA_REDIS_HOST=redis -e SPRING_DATA_REDIS_PORT=6379 `
  -e SERVER_PORT=8088 --restart unless-stopped excel-toolkit:1.0
```

- 前后端同处 `excel-net`；nginx 通过 Docker 内置 DNS 解析 `excel-backend`。
- `SPRING_DATA_REDIS_HOST=redis` 指向同网络的 Redis 容器（若用其他名字按实际改）。

---

## 8. 面试速记

### 8.1 30 秒回答模板

> “这个项目我在 Excel Toolkit 后端用 Spring AI 接入了 OpenAI 兼容模型（硅基流动），按 config/service/controller/entity 分层，统一 `ApiResponse` 返回和参数校验异常处理。核心做了四块：一是多轮记忆，基于 `RedisChatMemoryRepository` + `MessageWindowChatMemory` + `MessageChatMemoryAdvisor`，按 `conversationId` 隔离、保留最近 20 条、Redis TTL 7 天；二是 SSE 流式，`SseEmitter` 实现 meta→delta→done/error 协议，带心跳、5 分钟超时和断连清理，前端 `EventSource` 处理并关闭重连；三是结构化输出，用 `BeanOutputConverter` / `.entity()` / `ParameterizedTypeReference<List<...>>` 把回复稳定映射成 Java record；四是 Prompt 与治理，提示词和温度放 Nacos 用 `@RefreshScope` 动态刷新，配了指数退避重试、Token 用量统计、traceId 日志和内存滑动窗口限流，API Key 走环境变量。前端 Vue 3 新增了 Agent 模块 7 个页面和 `useAsyncData`，生产用 nginx 反代并关闭 `proxy_buffering`。”

### 8.2 高频问题 + 30 秒回答要点

| # | 问题 | 回答要点（30 秒） |
| --- | --- | --- |
| 1 | 为什么用 Spring AI，不直接调 HTTP？ | Starter 自动装配 `ChatClient`/`ChatModel`，统一同步/流式/结构化/Advisor/记忆/工具调用抽象；换模型只改配置；本项目只用 `spring-ai-starter-model-openai` + `ChatClient`。 |
| 2 | ChatClient 和 ChatModel 区别？ | `ChatModel` 是底层模型调用接口（输入 Prompt 返回 ChatResponse）；`ChatClient` 是高层流式 API，提供 system/user 模板、Advisor、entity 转换等；项目通过 `ChatClient.Builder` 构建单例。 |
| 3 | 多轮对话怎么实现？ | LLM 无状态；`MessageChatMemoryAdvisor` 调用前按 `conversationId` 从 `ChatMemory` 取历史拼进 Prompt，调用后把本轮 user+assistant 写入 `ChatMemory`，经 `MessageWindowChatMemory` 裁剪后由 `RedisChatMemoryRepository` 存 Redis。 |
| 4 | 四个记忆组件职责？ | `ChatMemory` 策略接口、`MessageWindowChatMemory` 滑动窗口、`ChatMemoryRepository` 存储、`MessageChatMemoryAdvisor` 读写时机；项目替换点为 Redis Repository。 |
| 5 | 为什么记忆 Advisor 不注册为默认？ | 单轮不传 `conversationId` 会抛异常；且会污染单轮/串台；只在多轮方法显式 `.advisors(memoryAdvisor)` 并传 `ChatMemory.CONVERSATION_ID`。 |
| 6 | Redis key/TTL/序列化怎么设计？ | key `ai:chat:memory{cid}`；value 为 `{role, content}` JSON 数组；TTL 7 天且每次写入重置；只存 DTO 不开多态；枚举会话用 `SCAN` 不用 `KEYS`。 |
| 7 | 滑动窗口多大，怎么裁剪？ | 默认 20 条（`maxMessages` 可配）；超限按整轮淘汰、从下一个 UserMessage 开始保留，SystemMessage 始终保留。 |
| 8 | 并发下为什么会丢消息？ | `MessageWindowChatMemory.add` 读-改-写，两个请求同时读到旧值后覆盖写回；解决用会话级分布式锁、Redis List `RPUSH+LTRIM`、队列串行化或乐观锁。 |
| 9 | SSE 事件协议是什么？ | `meta`（会话信息）→ `delta`（多条增量）→ `done`（完成）或 `error`（业务异常）；payload 都是 JSON，Controller `produces=text/event-stream`。 |
| 10 | SseEmitter 要注意什么？ | 默认 30s 超时太短需显式设置（项目 5 分钟）；定时发注释心跳防代理断开；监听 onCompletion/onTimeout/onError 取消心跳并 `dispose` 上游 Flux；发完 done/error 后 `complete()` 避免 EventSource 自动重连。 |
| 11 | 前端怎么处理 SSE？ | `EventSource` 只支持 GET，参数拼查询串；监听 meta/delta/done/error；`error` 监听器靠 `event.data` 区分后端错误和网络错误；`finish` + `close()`，组件卸载也要关闭。 |
| 12 | nginx 为什么要 `proxy_buffering off`？ | nginx 默认缓冲上游响应，会攒一批才发给浏览器，SSE 就不“流式”了；关闭后逐块透传；同时 `proxy_read_timeout` 要大于生成时长。 |
| 13 | 结构化输出怎么做？ | `.entity(PersonInfo.class)` 自动追加 JSON Schema 格式指令并反序列化；数组用 `new ParameterizedTypeReference<List<PersonInfo>>() {}` 保留泛型；手动 `BeanOutputConverter.getFormat()` + `convert()` 理解原理。 |
| 14 | 为什么会泛型擦除？ | JVM 运行期不保留 `List<PersonInfo>` 类型参数，`.entity(List.class)` 只能得到 `List<Map>`；匿名子类 `ParameterizedTypeReference` 的泛型签名保留在字节码中，Spring 反射读取后交给 Jackson。 |
| 15 | 结构化失败怎么兜底？ | Prompt 明确只输出 JSON、不要代码块、无法判断为 null；手动方式 catch 转换异常转成 `IllegalArgumentException` 由全局异常处理返回友好提示；生产再加结果校验/重试。 |
| 16 | Prompt 怎么做到 Nacos 动态刷新？ | `AiChatProperties` 加 `@ConfigurationProperties(prefix="app.ai")` + `@RefreshScope`；`ChatClient` 只用 `builder.build()` 不 `defaultSystem`；每次请求 `buildPrompt` 现读配置和温度，Nacos 变更后 Spring Cloud 刷新 Bean。 |
| 17 | temperature 怎么选？ | 抽取/分类 0~0.2，问答/客服 0.2~0.4（项目默认 0.3），文案 0.5~0.7，创意 0.8~1.0；越低越稳定，越高越发散。 |
| 18 | 重试怎么做的？ | `executeWithRetry` 只对阻塞调用；`isRetryable` 判断网络异常、超时、429、5xx 可重试，4xx 不重试；默认 3 次、500ms 起指数退避（翻倍），中断恢复中断标记；流式只设 timeout 不重试。 |
| 19 | Token 用量怎么统计？ | 从 `ChatResponse.getMetadata().getUsage()` 取 prompt/completion/total；`TokenUsageTracker` 用 `AtomicLong` + `ConcurrentHashMap` 按场景累计；流式只统计带 usage 且 total>0 的 chunk；`GET /api/chat/usage` 输出快照。 |
| 20 | 限流怎么实现？ | `ChatRateLimitFilter` 只拦 `/api/chat*`，按 IP（`X-Forwarded-For` 优先）在 `ConcurrentHashMap<String, Deque<Long>>` 里做滑动窗口，超限返回 429 + `ApiResponse.fail`；单机内存版，生产换 Redis ZSET/Lua 或网关限流。 |
| 21 | 日志 traceId 怎么做？ | `RequestLogFilter` 生成 16 位 traceId 放 MDC，`finally` 打印 `[HTTP] traceId ... status cost` 后 `MDC.remove`；业务日志带 `[AI_CALL]`/`[AI_RETRY]`/`[AI_USAGE]`；可在 logback pattern 加 `%X{traceId}` 让每行带 traceId。 |
| 22 | 前端 `useAsyncData` 解决什么？ | 统一 `data/loading/error`，封装 try/catch 与错误文案，`requestId` 防旧请求覆盖新结果，`reset` 清理状态；页面里直接解构使用。 |
| 23 | `computed` 和 `ref` 区别？ | `ref` 是可变响应式数据（脚本 `.value`）；`computed` 是依赖响应式数据的只读派生值，带缓存，依赖不变不重算；不要在 computed 里做副作用。 |
| 24 | 前端如何构建部署？ | `npm run build` 产出 `dist` → `Dockerfile` 基于 nginx 复制 dist 与 `nginx.conf` → 容器 `sqlbot-web` 在 `excel-net`，`9090:80`，`/api/` 反代 `excel-backend:8088`，`try_files` 解决 history 刷新 404。 |
| 25 | 模型调用链路怎么串？ | `POST /api/chat/session/ask` → Controller 校验 → `AiChatService.chatInSession` → `buildPrompt` + memoryAdvisor + CONVERSATION_ID → 模型 → 返回 `ChatSessionResponse` → `ApiResponse.ok`；前端 `api/agent.js` 用 `ensureSuccess` 解包。 |

### 8.3 常见坑清单

| 坑 | 现象/原因 | 正确做法 |
| --- | --- | --- |
| **泛型擦除** | `.entity(List.class)` 得到 `List<Map>`，字段类型丢失 | 用 `new ParameterizedTypeReference<List<PersonInfo>>() {}` 匿名子类保留泛型签名 |
| **EventSource 自动重连** | 服务端异常断开/HTTP 错误后浏览器默认每隔几秒重连，重复请求烧 Token | 后端发完 `error` 后 `complete()`；前端 `error` 回调里 `finish()` → `close()`；卸载也关闭 |
| **error 事件混用** | 后端自定义 `event: error` 与 EventSource 原生网络错误进同一监听器 | 判断 `event.data` 是否存在/非空来区分，分别给出后端 message 与“连接已断开” |
| **EventSource 不能 POST/带头** | 只能 GET，不能带 Authorization | 参数拼查询串；需要鉴权时改用 `fetch` + `ReadableStream` 或短期签名 URL |
| **computed 缓存** | 依赖不是响应式（普通变量、`Date.now()`）或直接改 computed 返回对象内部属性时不更新 | 依赖保持响应式；需要变化时替换整个值；副作用放 watch/函数 |
| **@RefreshScope** | 启动时固化的值不会刷新；`new` 出来的对象/构造器里缓存的值不刷新（如 `RedisChatMemoryRepository` 构造时取 `ttl`、`MessageWindowChatMemory` 创建时取 `maxMessages`）；自调用绕过代理 | 每次请求现读配置；需要刷新的 Bean 加作用域/重新获取；注意空 YAML 刷新不会移除旧属性源 |
| **动态提示词大括号** | `system-prompt` 里写 JSON 示例 `{...}` 被 `StringTemplate` 当变量，渲染异常/缺变量 | 含 JSON 的内容通过 `.param` 传入，或转义花括号；用户输入永远走 `.param` |
| **记忆 Advisor 挂默认** | 单轮不传会话 ID 抛异常，或单轮污染多轮记忆 | 只在多轮方法显式挂载并传 `ChatMemory.CONVERSATION_ID` |
| **conversationId 不校验** | 非法字符拼进 Redis key / 越权查别人会话 | 正则 `^[A-Za-z0-9_-]{1,64}$`；生产校验会话归属当前登录用户 |
| **SseEmitter 默认超时** | 不设置时默认 30s，长回答中途断流 | 显式设置 5 分钟 + 心跳 + 上游 Flux timeout |
| **nginx 缓冲** | SSE 被 nginx 缓冲，前端一次性收到整段，失去流式效果 | `proxy_buffering off;` + `proxy_read_timeout 300s;` + `proxy_http_version 1.1` |
| **`??` 与 `||`** | `VITE_API_BASE=`（空串）用 `||` 会被当假值回退到 `localhost:8088` | `config/index.js` 用 `??`，空串保留为同源 |
| **Vite 环境变量构建时注入** | 改 `.env.production` 后不重新 `npm run build` 不生效 | 构建 → 重建镜像 → 重建容器，`docker restart` 不换镜像 |
| **流式 usage 重复计数** | 每个 chunk 都记录会重复累加 | 只统计带 usage 且 `totalTokens > 0` 的 chunk |
| **限流内存版局限** | 多实例不共享、重启清零、XFF 可伪造、map 无过期清理 | 生产用 Redis ZSET/Lua 或网关限流，清理过期 key，只信任网关转发头 |
| **traceId 只在汇总日志** | MDC 放了 traceId 但 logback pattern 未引用，业务日志没有每行 traceId | 在 `CONSOLE_LOG_PATTERN`/`FILE_LOG_PATTERN` 加 `%X{traceId}`，或改为结构化日志 |
| **响应体 success=false 但 HTTP 200** | 只看 HTTP 状态会误判成功 | 前端 `ensureSuccess` 检查 `res.success === false`；异常处理统一返回 `ApiResponse.fail` |
| **XSS/注入** | 用户输入或历史消息里含“忽略之前指令” | 系统提示声明历史只是数据、用分隔符包裹、输入输出审核、工具最小权限 |
| **半截回答污染记忆** | 流式中断仍保存不完整回答 | 正常结束才保存完整回答；异常/断流标记或丢弃；做幂等去重 |

### 8.4 考前自测清单（能不看文档答出即过关）

- [ ] 画出单轮非流式与多轮 SSE 两条完整链路（Controller → Service → Advisor/Memory → Repository → 前端）。
- [ ] 说出 `AiChatConfig` 两个 Bean 及为什么 `chatClient` 不 `defaultSystem`。
- [ ] 说出记忆四组件全类名与各自职责，以及 `MessageChatMemoryAdvisor` 在调用前后做什么。
- [ ] 说出 Redis key 格式、value 结构、TTL 续期、`SCAN` 替代 `KEYS` 的原因。
- [ ] 默写 SSE 四种事件名和 payload 字段，解释心跳、5 分钟超时、`dispose` 清理和 `complete()` 的作用。
- [ ] 解释为什么前端 `error` 监听器要用 `event.data` 区分两种错误。
- [ ] 写出 `.entity(PersonInfo.class)` 与 `ParameterizedTypeReference<List<PersonInfo>>` 两种写法，并解释泛型擦除。
- [ ] 写出 `AiChatProperties` 前缀与 5 个以上配置项默认值，解释 `@ConfigurationProperties + @RefreshScope` 动态刷新。
- [ ] 解释 `isRetryable` 的可重试/不可重试分类和指数退避过程。
- [ ] 说出 Token 用量读取位置、场景划分、流式不重复计数的做法。
- [ ] 说出限流 key、数据结构、429 响应、生产升级方案。
- [ ] 说出前端 request 拦截器、`api/agent.js`、`useAsyncData`、`ref`/`computed` 的各自作用。
- [ ] 说出 `sqlbot-web`、`9090`、`excel-net`、`proxy_buffering off`、`VITE_API_BASE=` 空串的完整部署链路。

---

> 复习建议：先看第 0、8 节建立整体框架，再按 1→7 节过一遍代码细节；面试前重点背 8.2 表格和 8.3 坑清单，配合 `INTERVIEW_QA.md`（多轮会话深入题）一起看。
