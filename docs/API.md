# RAG 新增接口文档

> 本文档仅覆盖本次新增的 RAG 接口：异步入库与任务查询、多轮 RAG 追问、检索链路 Trace、LLM-as-a-Judge 评估、用户反馈与 Bad Case 收集。
> 旧 RAG 接口（`/api/rag/ingest`、`/api/rag/upload`、`/api/rag/query`、`/api/rag/documents` 等）、版本化接口（`/api/rag/versions/**`）、聊天接口与 Excel 接口清单见根目录 [README.md](../README.md) 的「API 接口清单」。

## 基础地址

| 访问方式 | 基础地址 | 说明 |
| --- | --- | --- |
| 直连后端 | `http://localhost:8088` | 后端服务默认端口（`server.port`）；若本地/Nacos 覆盖了端口，以实际端口为准 |
| 前端 nginx 代理 | `http://localhost:9090` | 前端容器对外端口，nginx 将 `/api/` 反向代理到后端 `excel-backend:8088` |

请求路径均以 `/api/rag` 开头；经前端 nginx 访问时直接使用 `/api/rag/...` 即可（同源代理）。

## 统一响应格式

所有接口统一返回项目的 `ApiResponse` 结构，字段固定为 `success` / `message` / `data`（没有 `code` 字段）：

成功：

```json
{
  "success": true,
  "message": "请求成功",
  "data": {}
}
```

失败（参数校验失败、业务参数错误、服务异常等）：

```json
{
  "success": false,
  "message": "可读的错误信息",
  "data": null
}
```

说明：

- 多数成功接口的 `message` 为 `请求成功`；`POST /api/rag/feedback` 为 `反馈已记录`（`data` 为 `null`）。
- 参数校验失败返回 `success=false`，`message` 为第一条字段校验错误；`IllegalArgumentException` 返回 `success=false` 与原始可读原因。
- 业务失败通常仍为 HTTP 200；`ChatRateLimitFilter` 对 `/api/chat*` 与 `/api/rag*` 的按 IP 内存限流超限时返回 HTTP 429，响应体同样是上述 `success=false` 结构。

## 接口一览

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/rag/ingest/async` | 异步文本入库，立即返回任务信息（`IngestionJobInfo`） |
| GET | `/api/rag/jobs/{jobId}` | 查询单个异步入库任务状态 |
| GET | `/api/rag/jobs` | 查询最近异步入库任务列表（`limit` 默认 20，范围 1~100） |
| POST | `/api/rag/query` | 检索问答，新增可选 `conversationId` 支持多轮指代消歧 |
| POST | `/api/rag/query/trace` | 检索链路 Trace 调试 |
| POST | `/api/rag/eval/judge` | LLM-as-a-Judge 单次问答质量评估 |
| POST | `/api/rag/feedback` | 提交赞/踩反馈 |
| GET | `/api/rag/feedback/badcases` | 查询点踩 Bad Case 列表（`limit` 默认 20，范围 1~100） |

---

## 1. 异步入库与任务状态查询

### 1.1 异步文本入库

- **接口**：`POST /api/rag/ingest/async`
- **Content-Type**：`application/json`
- **请求体**（`RagIngestRequest`）：

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `title` | string | 否 | 文档标题；为空/空白时使用 `未命名文档`，非空时去除首尾空白 |
| `content` | string | 是 | 文档内容；`@NotBlank`，最长 200000 字符 |

```json
{
  "title": "SpringAI笔记.md",
  "content": "# 标题\n正文内容..."
}
```

- **行为说明**：
  - 立即创建或复用入库任务并返回任务信息（`data` 为 `IngestionJobInfo`），后台线程池异步完成切片、Embedding 与 Milvus 写入。
  - 幂等键由 `tenantId=default`、`kbId=default`、`title`（去空白后）与 `content` 的 SHA-256 拼接生成（即同一标题 + 同一内容视为同一任务）：
    - 已存在状态为 `PENDING` / `PROCESSING` / `READY` 的任务：直接复用并返回该任务，**不会重复提交**后台任务；
    - 已存在状态为 `FAILED` 的任务：重置为 `PENDING`（清空 `errorMessage`，保留 `retryCount`）并重新提交后台任务；
    - 不存在：创建 `PENDING` 任务并提交后台任务。
  - 任务状态流转：`PENDING`（已创建/排队）→ `PROCESSING`（后台开始执行）→ `READY`（成功）或 `FAILED`（失败，写入 `errorMessage`，`retryCount` 加 1）。
  - `documentId` / `versionId` 在后台创建或命中已有文档版本后回填；任务处于 `PENDING` 或后台处理早期时可能为 `null`。
  - 接口返回的是提交时刻的任务快照，通常为 `PENDING` 或复用的已有状态；前端应使用 `GET /api/rag/jobs/{jobId}` 轮询最终状态。
- **返回 `data`**（`IngestionJobInfo`）：

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `id` | number | 任务 ID（`jobId`） |
| `tenantId` | string | 租户 ID，当前固定 `default` |
| `kbId` | string | 知识库 ID，当前固定 `default` |
| `documentId` | number \| null | 关联的 `kb_document.id` |
| `versionId` | number \| null | 关联的 `kb_document_version.id` |
| `status` | string | `PENDING` / `PROCESSING` / `READY` / `FAILED` |
| `retryCount` | number | 失败重试计数（失败 +1，成功保持） |
| `idempotencyKey` | string | 幂等键（SHA-256 十六进制，64 位） |
| `errorMessage` | string \| null | 失败原因；成功/处理中为 `null` |
| `createdAt` | string | 创建时间（ISO 本地时间，如 `2026-12-22T19:00:00`） |
| `updatedAt` | string | 最近更新时间（ISO 本地时间） |

示例：

```json
{
  "success": true,
  "message": "请求成功",
  "data": {
    "id": 12,
    "tenantId": "default",
    "kbId": "default",
    "documentId": null,
    "versionId": null,
    "status": "PENDING",
    "retryCount": 0,
    "idempotencyKey": "a1b2c3d4e5f6...（64 位十六进制）",
    "errorMessage": null,
    "createdAt": "2026-12-22T19:00:00",
    "updatedAt": "2026-12-22T19:00:00"
  }
}
```

校验失败示例：

```json
{
  "success": false,
  "message": "content 不能为空",
  "data": null
}
```

### 1.2 查询单个入库任务状态

- **接口**：`GET /api/rag/jobs/{jobId}`
- **路径参数**：`jobId`（整数，任务 ID）
- **说明**：返回单个 `IngestionJobInfo`，供前端轮询。任务不存在时返回 `success=false`，`message` 为 `入库任务不存在: {jobId}`：

```json
{
  "success": false,
  "message": "入库任务不存在: 999",
  "data": null
}
```

成功返回 `data` 为完整 `IngestionJobInfo`（字段同 1.1）：

```json
{
  "success": true,
  "message": "请求成功",
  "data": {
    "id": 12,
    "tenantId": "default",
    "kbId": "default",
    "documentId": 5,
    "versionId": 9,
    "status": "READY",
    "retryCount": 0,
    "idempotencyKey": "a1b2c3d4e5f6...（64 位十六进制）",
    "errorMessage": null,
    "createdAt": "2026-12-22T19:00:00",
    "updatedAt": "2026-12-22T19:00:05"
  }
}
```

### 1.3 查询最近入库任务列表

- **接口**：`GET /api/rag/jobs?limit=20`
- **查询参数**：`limit` 可选，默认 `20`；服务端收敛到 `1~100`（小于 1 按 1，大于 100 按 100）。
- **排序**：按任务 `id` 倒序（最近创建的在前）。
- **返回 `data`**：`IngestionJobInfo` 数组，字段同 1.1。

```json
{
  "success": true,
  "message": "请求成功",
  "data": [
    {
      "id": 12,
      "tenantId": "default",
      "kbId": "default",
      "documentId": 5,
      "versionId": 9,
      "status": "READY",
      "retryCount": 0,
      "idempotencyKey": "a1b2c3d4e5f6...（64 位十六进制）",
      "errorMessage": null,
      "createdAt": "2026-12-22T19:00:00",
      "updatedAt": "2026-12-22T19:00:05"
    }
  ]
}
```

---

## 2. 多轮 RAG 追问问答

### 2.1 检索问答（新增可选 `conversationId`）

- **接口**：`POST /api/rag/query`
- **Content-Type**：`application/json`
- **请求体**（`RagQueryRequest`）：

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `question` | string | 是 | 用户问题；`@NotBlank`，最长 2000 字符 |
| `topK` | number | 否 | 最终保留条数；为 `null` 或 `<= 0` 时使用 `app.rag.top-k`（默认 4）；大于 20 时收敛为 20 |
| `conversationId` | string | 否 | 多轮会话 ID；格式 `^[A-Za-z0-9_-]{1,64}$`（字母、数字、下划线、连字符，1~64 位）；`null` 或空串 `""` 表示不启用多轮记忆。格式非法时返回 `success=false`，`message` 为 `conversationId 只能包含字母、数字、下划线和连字符，长度 1-64` |

```json
{
  "question": "它的过期时间和最大消息数怎么配？",
  "topK": 3,
  "conversationId": "conv-1001"
}
```

- **行为说明**：
  - 检索流程：安全检查（Prompt 注入检测）→ 查询改写（`app.rag.query-rewrite-enabled` 开启时；只用于检索，最终回答仍使用原 `question`）→ 混合粗筛（Milvus 向量检索 + PostgreSQL `kb_chunk` 关键词检索）→ 排序去重 → Rerank 精排 → 生成回答。
  - `conversationId` 非空时：
    - 读取该会话的 `ChatMemory` 历史（Redis key `ai:chat:memory{conversationId}`，`MessageWindowChatMemory` 默认最多保留 20 条消息、TTL 默认 7 天）；多轮查询改写使用最近最多 6 条历史消息做指代消歧；
    - 生成本轮回答后（**包括无召回时的兜底回答**），把本轮 `UserMessage(question)` 与 `AssistantMessage(answer)` 写入同一个 `chatMemory`，保证下一轮追问仍有历史可做指代消歧；
    - 会话记忆写入失败只记录 `warn` 日志，不影响本次回答返回。
  - `conversationId` 为空/`null` 时不读取也不写入会话记忆，与旧 `/api/rag/query` 行为一致。
  - 无召回时返回兜底回答 `知识库中没有找到相关内容，请先上传文档或换个问法。`，`sources` 为空数组。
  - 该接口受成本护栏 `AiGuardAspect` 保护（scene=`rag`）：回答缓存、Redis 令牌桶与按 uid 日预算；缓存 key 包含 `question`、`topK`（非空时）与 `conversationId`（非空时），不同会话相同问题不会串用缓存，命中缓存时直接返回缓存响应。
- **返回 `data`**（`RagQueryResponse`，与旧 `/api/rag/query` 一致）：

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `question` | string | 原始用户问题 |
| `answer` | string | 模型回答（或兜底回答） |
| `sources` | array | 引用来源列表，元素为 `RagSource` |

`RagSource`：

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `chunkId` | string | 切片 ID |
| `title` | string | 文档标题 |
| `snippet` | string | 命中片段（按改写后查询匹配关键词截取，长度默认 200 字符） |
| `score` | number | 相关性分数（保留 4 位小数） |

```json
{
  "success": true,
  "message": "请求成功",
  "data": {
    "question": "它的过期时间和最大消息数怎么配？",
    "answer": "在 app.ai.memory 下配置 max-messages 与 ttl…… [来源: SpringAI笔记.md]",
    "sources": [
      {
        "chunkId": "6f1c2a9b8d7e4f30a1b2c3d4e5f60718",
        "title": "SpringAI笔记.md",
        "snippet": "…memory 的 max-messages 默认 20，ttl 默认 7d…",
        "score": 0.9123
      }
    ]
  }
}
```

---

## 3. 检索链路 Trace 调试

### 3.1 获取单次查询完整链路 Trace

- **接口**：`POST /api/rag/query/trace`
- **Content-Type**：`application/json`
- **请求体**：同 `/api/rag/query`（`RagQueryRequest`：`question` 必填；`topK`、`conversationId` 可选，校验规则相同）。
- **行为说明**：
  - 与 `query` 共用同一次检索 + 精排 + 生成流程，`beforeRerank` / `afterRerank` / `answer` / `sources` 来自同一次检索与模型生成，**不会**为 Trace 额外执行一遍检索或重复调用 LLM。
  - `conversationId` 校验、会话记忆读取与写回行为与 `/api/rag/query` 完全一致。
  - 不经过 `AiGuardAspect` 的回答缓存/令牌桶/日预算（该切面只拦截 `RagController.query`）。
- **返回 `data`**（`RagTraceResponse`）：

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `traceId` | string | 本次 Trace ID，格式 `rag-{十六进制时间戳}` |
| `originalQuestion` | string | 原始用户问题 |
| `rewrittenQuery` | string | 查询改写后的检索查询（未开启改写或改写失败时等于原问题） |
| `vectorHits` | number | Milvus 向量粗筛命中数 |
| `keywordHits` | number | PostgreSQL 关键词粗筛命中数 |
| `beforeRerank` | array | 合并去重（按向量分倒序）后的候选，元素为 `TraceCandidate` |
| `afterRerank` | array | Rerank 精排后的最终候选，元素为 `TraceCandidate` |
| `answer` | string | 模型回答（或兜底回答） |
| `sources` | array | 引用来源 `RagSource` 数组（`chunkId` / `title` / `snippet` / `score`） |
| `searchCostMs` | number | 查询改写 + 混合粗筛耗时（毫秒） |
| `totalCostMs` | number | 整个 Trace 请求总耗时（毫秒，含精排与模型生成） |

`TraceCandidate`：

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `chunkId` | string | 切片 ID |
| `title` | string | 文档标题 |
| `score` | number | 分数（保留 4 位小数；`beforeRerank` 为粗筛/向量分，`afterRerank` 为精排分） |

```json
{
  "success": true,
  "message": "请求成功",
  "data": {
    "traceId": "rag-1948d2a1b",
    "originalQuestion": "它怎么实现多轮记忆？",
    "rewrittenQuery": "Spring AI 是如何实现多轮会话记忆的？",
    "vectorHits": 5,
    "keywordHits": 2,
    "beforeRerank": [
      { "chunkId": "c1", "title": "SpringAI笔记.md", "score": 0.78 }
    ],
    "afterRerank": [
      { "chunkId": "c1", "title": "SpringAI笔记.md", "score": 0.94 }
    ],
    "answer": "...",
    "sources": [
      {
        "chunkId": "c1",
        "title": "SpringAI笔记.md",
        "snippet": "...",
        "score": 0.94
      }
    ],
    "searchCostMs": 48,
    "totalCostMs": 920
  }
}
```

---

## 4. LLM-as-a-Judge 质量评估

### 4.1 单次问答自动打分

- **接口**：`POST /api/rag/eval/judge`
- **Content-Type**：`application/json`
- **请求体**（复用 `RagQueryRequest`）：`question` 必填（最长 2000）；`topK` 可选（同 `/api/rag/query` 的默认与上限规则）；`conversationId` 可选，若传入仍需满足格式校验，但**不参与评估**（评估内部按单轮 `query(question, topK)` 执行，不读写会话记忆）。
- **行为说明**：
  - 先执行一次 RAG 问答（检索 + 生成），再把问题、召回上下文与模型回答交给裁判模型打分。
  - 解析裁判输出时兼容空响应、Markdown 代码块（` ```json ` / ` ``` `）包裹以及 JSON 前后的说明文字；分数统一收敛到 `0~1`（负数或非法值按 `0`，大于 `1` 按 `1`）。
  - 解析失败或裁判返回为空时不抛异常：三个分数为 `0`，`reason` 给出可读原因（如 `评估返回为空`、`评估解析失败：响应中未找到 JSON`、`评估解析异常: ...`）。
- **返回 `data`**（`RagJudgeResponse`）：

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `question` | string | 原始用户问题 |
| `answer` | string | 被评估的 RAG 回答 |
| `faithfulness` | number | 忠实度评分（0~1） |
| `answerRelevance` | number | 答案相关性评分（0~1） |
| `contextPrecision` | number | 上下文精确率评分（0~1） |
| `reason` | string | 裁判给出的简短中文评价或解析失败原因 |
| `sources` | array | 本次问答的召回来源 `RagSource` 数组 |

```json
{
  "success": true,
  "message": "请求成功",
  "data": {
    "question": "Spring AI 多轮会话记忆是怎么实现的？",
    "answer": "...",
    "faithfulness": 0.95,
    "answerRelevance": 0.92,
    "contextPrecision": 0.88,
    "reason": "回答严格基于召回上下文，无编造内容，切题完整。",
    "sources": [
      {
        "chunkId": "c1",
        "title": "SpringAI笔记.md",
        "snippet": "...",
        "score": 0.94
      }
    ]
  }
}
```

---

## 5. 用户反馈（赞/踩 + Bad Case 收集）

### 5.1 提交赞/踩反馈

- **接口**：`POST /api/rag/feedback`
- **Content-Type**：`application/json`
- **请求体**（`RagFeedbackRequest`）：

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `question` | string | 是 | 用户问题（`@NotBlank`） |
| `answer` | string | 否 | 被反馈的回答 |
| `rating` | string | 是 | 仅支持 `UP` 或 `DOWN`；为空返回 `rating 不能为空`，其他值返回 `rating 仅支持 UP 或 DOWN` |
| `reason` | string | 否 | 反馈原因（如「没有召回到配置示例」） |
| `traceId` | string | 否 | 关联的 Trace ID，最长 64 字符（超出返回 `traceId 长度不能超过 64`） |

```json
{
  "question": "Spring AI 多轮会话记忆是怎么实现的？",
  "answer": "...",
  "rating": "DOWN",
  "reason": "没有召回到配置示例",
  "traceId": "rag-1948d2a1b"
}
```

- **返回**：`data` 为 `null`，`message` 为 `反馈已记录`：

```json
{
  "success": true,
  "message": "反馈已记录",
  "data": null
}
```

校验失败示例：

```json
{
  "success": false,
  "message": "rating 仅支持 UP 或 DOWN",
  "data": null
}
```

### 5.2 查询点踩 Bad Case 列表

- **接口**：`GET /api/rag/feedback/badcases?limit=20`
- **查询参数**：`limit` 可选，默认 `20`；服务端收敛到 `1~100`（小于 1 按 1，大于 100 按 100）。
- **说明**：仅返回 `rating = 'DOWN'` 的反馈，按 `id` 倒序（最新在前）。
- **返回 `data`**：`RagFeedbackInfo` 数组。

`RagFeedbackInfo`：

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `id` | number | 反馈记录 ID |
| `question` | string | 用户问题 |
| `answer` | string \| null | 被反馈的回答 |
| `rating` | string | `UP` / `DOWN`（此列表只返回 `DOWN`） |
| `reason` | string \| null | 反馈原因 |
| `traceId` | string \| null | 关联 Trace ID |
| `createdAt` | string | 创建时间（ISO 本地时间，如 `2026-12-22T19:05:00`） |

```json
{
  "success": true,
  "message": "请求成功",
  "data": [
    {
      "id": 3,
      "question": "Spring AI 多轮会话记忆是怎么实现的？",
      "answer": "...",
      "rating": "DOWN",
      "reason": "没有召回到配置示例",
      "traceId": "rag-1948d2a1b",
      "createdAt": "2026-12-22T19:05:00"
    }
  ]
}
```

---

## 6. 与旧接口 / 版本化接口的边界

- 本文档只描述上述 8 个新增接口；旧 `/api/rag/query` 仍可用（不传 `conversationId` 即保持原行为），旧接口与 `/api/rag/versions/**` 的完整清单见 [README.md](../README.md)。
- 旧 `/api/rag/query` **不按版本过滤**，始终检索默认知识库；需要版本隔离请使用 `/api/rag/versions/query`。
- 文档列表、删除与入库的元数据事实源已统一为 PostgreSQL：`GET/DELETE /api/rag/documents` 读写 PostgreSQL 中的生效文档/版本，并同步删除 Milvus 向量；不再依赖 Redis `rag:doc:*` / `rag:vdoc:*` 注册表。
