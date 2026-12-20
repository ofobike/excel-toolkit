# Spring AI 学习清单

> **学习规则：** 每完成一项，把对应条目的 `[ ]` 改为 `[x]`，并按需补充学习笔记或验证记录。
>
> **更新时间：** 2026-12-20
>
> **当前进度：** 已完成 15/22 项（基础接入与工程封装 + 阶段一问答基础 + 阶段二 RAG）；阶段三、阶段四待推进；建议下一步从阶段三的「用 @Tool 定义工具」开始。

## 已完成

- [x] 接入硅基流动模型（Spring AI OpenAI starter + ChatClient）—— 跑通模型调用链路，能通过 ChatClient 向硅基流动发起对话并接收响应。
- [x] ChatController 分层封装（config/service/entity/controller）—— 按配置、服务、实体、接口四层拆分，职责清晰，便于后续扩展。
- [x] 统一返回 ApiResponse —— 接口使用统一响应结构，便于前端一致处理成功与错误结果。
- [x] 参数校验与异常处理 —— 请求参数接入 Bean Validation 校验，并通过全局异常处理返回可读的错误信息。

## 阶段一：问答基础

- [x] 多轮对话/会话记忆（ChatMemory 或 sessionId）—— 让同一会话能够携带上下文连续追问，理解会话隔离与记忆窗口。实现说明：基于 Redis + ChatMemoryRepository + MessageWindowChatMemory + MessageChatMemoryAdvisor，支持 conversationId 会话隔离、TTL 7 天、滑动窗口保留最近 20 条消息。
- [x] 流式输出 SSE —— 使用流式接口逐步返回生成内容，前端实时展示输出并正确处理结束与异常。
- [x] 结构化输出 —— 将模型回复稳定映射为 Java 对象或 JSON，掌握输出转换器与格式约束。
- [x] Prompt 工程（模板/角色/温度参数、提示词放 Nacos）—— 用模板与角色设定控制回复风格，调整温度参数，并将提示词外置到 Nacos 动态管理。
- [x] 工程治理（超时重试、Token 用量统计、日志、限流、API Key 环境变量化）—— 补齐生产可用性：超时重试、Token 统计、关键链路日志、接口限流与密钥安全配置。

## 阶段二：RAG

- [x] 文档解析（txt/md，PDF/Word 用 Tika）—— 实现 md/txt 文档上传与解析：`POST /api/rag/upload` 仅接受 `.md`/`.markdown`/`.txt`，按 UTF-8 读取、去掉 UTF-8 BOM、校验空内容，文件名为 title；同时保留 `POST /api/rag/ingest` 文本 JSON 入库。PDF/Word 的 Tika 解析暂未接入，后续在 Controller 层按后缀扩展即可。
- [x] 切片策略 —— 先按 Markdown 一级/二级标题（`#`/`##`）切大段并跳过目录链接行，保留标题行；段内再用 `TokenTextSplitter` 按 `app.rag.chunk-size=400` 切分（`###` 及以下保留在正文里由 Token 切分）。每个切片生成稳定且可复现的 chunkId（`sha256(title:序号)` 前 32 位），写入 title/section 元数据，并输出 `[RAG_CHUNK]` 统计 chunks/avg/max/min 字符数。当前未启用重叠窗口，重叠切片可后续通过 splitter 参数扩展对比。
- [x] Embedding 与向量库（SimpleVectorStore → pgvector/Redis）—— 实际落地为「硅基流动 Embedding + Milvus」：`qwen3.7-text-embedding-flash`（1024 维，需与 collection `rag_docs` 的 `embedding-dimension` 一致），索引 IVF_FLAT、度量 COSINE；按 `embedding-batch-size=20` 分批写入（适配平台单次 embedding 上限）。文档注册表存 Redis（`rag:doc:{sha256(title)}` → 内容哈希 + chunkIds），内容未变跳过入库（幂等），内容变化则先删旧向量再写新向量，避免重复数据。
- [x] 召回调优（topK/阈值/rerank）—— 检索走 `SearchRequest.topK + similarityThreshold`，请求可传 `topK`（上限 20），阈值取 Nacos `app.rag.similarity-threshold`（`@RefreshScope` 动态刷新）。已完成 topK=2/4/8 与阈值 0.4/0.5/0.6 的对比实验（见文末「RAG 评测与参数对比」）；rerank 尚未接入，当前结论是阈值是影响召回通过率的主因。
- [x] 引用来源与兜底 —— 响应 `sources` 返回 chunkId/title/snippet/score（score 保留 4 位小数），snippet 按问题关键词滑动窗口截取（默认 200 字）；Prompt 要求只依据【参考资料】回答并用 `[来源: 标题]` 标注依据，上下文按 `maxContextChars=4000` 截断。检索结果为空或全部低于阈值时直接返回兜底话术「知识库中没有找到相关内容，请先上传文档或换个问法。」，不调用模型，节省 Token 与耗时；模型调用带指数退避重试并记录 `[RAG_QUERY]` 命中数/检索耗时/模型耗时与 Token 用量。
- [x] 效果评估 —— 建立 `rag-eval.json` 测试集（16 例，含 2 例知识库外问题用于验证兜底）与 `scripts/rag-eval.ps1` 评测脚本（PowerShell 7 运行，HTTP 调用 `/api/rag/query`，统计关键词命中 + 来源存在性，输出通过率、平均耗时、明细 CSV）。评测指标：通过 = 答案或来源片段命中任一 expectedKeywords，且 sources 数量符合 expectSource（false 时要求无来源）；结果导出 `rag-eval-result-*.csv`（已加入 .gitignore）。

## 阶段三：Tool Calling

- [ ] 用 @Tool 定义工具（查时间/查订单/调用 Excel 导出接口等）—— 将本地方法注册为工具，让模型在合适时机发起调用。
- [ ] 理解模型如何决定调用、传参与结果回填 —— 读懂工具调用的请求与响应过程，掌握参数描述和结果回传对模型决策的影响。
- [ ] 多工具与调用失败处理 —— 支持多个工具协作，处理参数错误、超时与工具异常并给出可恢复的回复。

## 阶段四：Spring AI Agent

- [ ] Advisor 组合 —— 理解并组合日志、记忆、RAG、安全等 Advisor，掌握请求处理链的顺序与生效方式。
- [ ] MCP 与 Nacos MCP Registry —— 了解 MCP 协议与工具发现机制，能将外部 MCP 服务接入并完成注册/发现。
- [ ] 多步骤编排 / Spring AI Alibaba Graph / 多 Agent —— 将复杂任务拆解为多步骤流程，了解 Graph 编排与多 Agent 协作方式。
- [ ] 可观测、评估与安全护栏 —— 建立链路追踪、指标监控、评估集与安全护栏，保障 Agent 稳定可控。

## 附：RAG 评测与参数对比（2026-12-20）

**评测口径**

- 知识库：`BASICS_KNOWLEDGE.md`（65 个切片，Milvus collection `rag_docs`）
- 测试集：`rag-eval.json` 共 16 例（Q01–Q14 为知识库内问题，Q15/Q16 为知识库外问题用于验证兜底）
- 运行方式：`pwsh -NoProfile -ExecutionPolicy Bypass -File scripts/rag-eval.ps1 -TopK <k> -OutFile <csv>`
- 通过判定：答案或来源片段命中任一 `expectedKeywords`，且 `expectSource=true` 时 `sources > 0`、`expectSource=false` 时 `sources = 0`
- 平均耗时为 16 次请求端到端均值（含 embedding 检索与 LLM 调用），走兜底的请求不调用模型，耗时明显更低
- 接口限流为 20 次/分钟，每组实验间隔 ≥ 65 秒执行，避免 429 影响结果

### 1. TopK 对比（similarity-threshold 固定 0.5）

| TopK | 通过数 | 通过率 | 平均耗时 | 失败用例 |
| --- | --- | --- | --- | --- |
| 2 | 11/16 | 68.8% | 4278 ms | Q04、Q05、Q08、Q13、Q14 |
| 4（默认） | 11/16 | 68.8% | 3739 ms | Q04、Q05、Q08、Q13、Q14 |
| 8 | 11/16 | 68.8% | 2216 ms | Q04、Q05、Q08、Q13、Q14 |

**结论：** TopK 从 2 调到 8，通过率均为 68.8%，失败用例完全一致；5 个失败用例都是因为 top1 相似度低于 0.5 被阈值过滤（`sources=0` 走兜底），增大 TopK 无法召回低分片段。TopK=4/8 的来源条数多于 TopK=2（TopK=8 时 Q01/Q02 返回 6 条、TopK=2 时返回 2 条），但未提升通过率。平均耗时主要受 LLM 调用波动影响（如 TopK=2 首题冷启动 31.3s、TopK=8 首题 6.1s；兜底请求仅 0.4–1.4s），不能仅凭单轮均值判断 TopK 对耗时的影响。保留默认 TopK=4。

### 2. 相似度阈值对比（topK 固定 4，Nacos `app.rag.similarity-threshold` 动态调整）

| similarity-threshold | 通过数 | 通过率 | 平均耗时 | 失败用例 |
| --- | --- | --- | --- | --- |
| 0.4 | 16/16 | 100% | 2898 ms | 无 |
| 0.5（默认） | 11/16 | 68.8% | 3739 ms | Q04、Q05、Q08、Q13、Q14 |
| 0.6 | 7/16 | 43.8% | 2101 ms | Q04、Q05、Q06、Q08、Q09、Q11、Q12、Q13、Q14 |

> 说明：0.5 组复用 TopK=4（阈值 0.5）的评测结果，配置条件一致。阈值实验通过 Nacos 配置 API 发布（发布前备份原始配置），`RagProperties` 带 `@RefreshScope`，发布后无需重启即生效；实验结束后已将 `app.rag.similarity-threshold` 恢复为 0.5、`app.rag.top-k` 恢复为 4，并重启 `excel-backend` 验证恢复（Q06 命中 1 条来源，Q04 走兜底）。

**结论：**

- 阈值 0.4：16/16 全部通过。原先在 0.5 下失败的 Q04（top1 0.4343）、Q05（0.4916）、Q08（0.4553）、Q13（0.4664）、Q14（0.4063）均被召回并回答正确；Q15/Q16 仍正确兜底（无来源），未引入知识库外误召回。
- 阈值 0.5（当前默认基线）：11/16，通过率 68.8%，平均耗时 3739 ms；5 个失败用例均因 top1 相似度落在 0.4–0.5 区间被过滤而返回兜底话术。
- 阈值 0.6：7/16，通过率 43.8%。除原有 5 例外，Q06（约 0.53）、Q09（0.5455）、Q11（约 0.57）、Q12（约 0.60）也因 top1 分数位于 [0.5, 0.6) 被过滤；平均耗时降到 2101 ms 是因为仅 7 次请求调用了模型，其余走兜底，并非检索质量提升。
- 调参建议：当前 16 例测试集与单文档知识库下，0.4 召回效果最好且不误召回库外问题，可考虑将默认阈值下调至 0.4；0.6 过于严格，不建议。需要注意 0.4 会引入更多低相关片段（Q05 仅 2 条、Q14 仅 1 条，top1 分数 0.41–0.49），在更大知识库上可能增加噪声与 Token 成本，且样本量仅 16 例，后续应扩充测试集复验，并可接入 rerank 做更精细的排序。

**评测基线：** 默认配置（topK=4、similarity-threshold=0.5）为 16 例 11 通过、通过率 68.8%、平均耗时约 3.7s；原始明细仅保存在本地被忽略的 `rag-eval-result-*.csv` 中，不提交仓库。
