# Spring AI 学习清单

> **学习规则：** 每完成一项，把对应条目的 `[ ]` 改为 `[x]`，并按需补充学习笔记或验证记录。
>
> **更新时间：** 2026-12-20
>
> **当前进度：** 已完成 5/22 项（基础接入与工程封装阶段），阶段一至阶段四待推进；建议下一步从阶段一的「流式输出 SSE」开始。

## 已完成

- [x] 接入硅基流动模型（Spring AI OpenAI starter + ChatClient）—— 跑通模型调用链路，能通过 ChatClient 向硅基流动发起对话并接收响应。
- [x] ChatController 分层封装（config/service/entity/controller）—— 按配置、服务、实体、接口四层拆分，职责清晰，便于后续扩展。
- [x] 统一返回 ApiResponse —— 接口使用统一响应结构，便于前端一致处理成功与错误结果。
- [x] 参数校验与异常处理 —— 请求参数接入 Bean Validation 校验，并通过全局异常处理返回可读的错误信息。

## 阶段一：问答基础

- [x] 多轮对话/会话记忆（ChatMemory 或 sessionId）—— 让同一会话能够携带上下文连续追问，理解会话隔离与记忆窗口。实现说明：基于 Redis + ChatMemoryRepository + MessageWindowChatMemory + MessageChatMemoryAdvisor，支持 conversationId 会话隔离、TTL 7 天、滑动窗口保留最近 20 条消息。
- [ ] 流式输出 SSE —— 使用流式接口逐步返回生成内容，前端实时展示输出并正确处理结束与异常。
- [ ] 结构化输出 —— 将模型回复稳定映射为 Java 对象或 JSON，掌握输出转换器与格式约束。
- [ ] Prompt 工程（模板/角色/温度参数、提示词放 Nacos）—— 用模板与角色设定控制回复风格，调整温度参数，并将提示词外置到 Nacos 动态管理。
- [ ] 工程治理（超时重试、Token 用量统计、日志、限流、API Key 环境变量化）—— 补齐生产可用性：超时重试、Token 统计、关键链路日志、接口限流与密钥安全配置。

## 阶段二：RAG

- [ ] 文档解析（txt/md，PDF/Word 用 Tika）—— 能将 txt/md 及 PDF/Word 文档读取为统一文本，掌握 Tika 的接入方式。
- [ ] 切片策略 —— 根据长度、段落或语义切分文档，理解重叠窗口与切片粒度对召回效果的影响。
- [ ] Embedding 与向量库（SimpleVectorStore → pgvector/Redis）—— 将切片向量化并写入向量库，能从 SimpleVectorStore 平滑升级到 pgvector/Redis。
- [ ] 召回调优（topK/阈值/rerank）—— 通过调整 topK、相似度阈值与 rerank 策略提升相关片段命中率。
- [ ] 引用来源与兜底 —— 回答附带原文出处；检索不到或置信度不足时给出可靠兜底回复。
- [ ] 效果评估 —— 建立问答测试集与评估指标，能对比不同切片、召回和模型配置的效果。

## 阶段三：Tool Calling

- [ ] 用 @Tool 定义工具（查时间/查订单/调用 Excel 导出接口等）—— 将本地方法注册为工具，让模型在合适时机发起调用。
- [ ] 理解模型如何决定调用、传参与结果回填 —— 读懂工具调用的请求与响应过程，掌握参数描述和结果回传对模型决策的影响。
- [ ] 多工具与调用失败处理 —— 支持多个工具协作，处理参数错误、超时与工具异常并给出可恢复的回复。

## 阶段四：Spring AI Agent

- [ ] Advisor 组合 —— 理解并组合日志、记忆、RAG、安全等 Advisor，掌握请求处理链的顺序与生效方式。
- [ ] MCP 与 Nacos MCP Registry —— 了解 MCP 协议与工具发现机制，能将外部 MCP 服务接入并完成注册/发现。
- [ ] 多步骤编排 / Spring AI Alibaba Graph / 多 Agent —— 将复杂任务拆解为多步骤流程，了解 Graph 编排与多 Agent 协作方式。
- [ ] 可观测、评估与安全护栏 —— 建立链路追踪、指标监控、评估集与安全护栏，保障 Agent 稳定可控。
