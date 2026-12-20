# Spring AI 多轮对话与会话记忆面试题（含参考答案）

> 项目实现：`RedisChatMemoryRepository` + `MessageWindowChatMemory` + `MessageChatMemoryAdvisor`，`conversationId` 隔离，滑动窗口 20 条，TTL 7 天。

## 一、基础概念

**1. LLM 有状态吗？多轮对话怎么实现？**

> LLM 本身是**无状态**的，每次推理只依赖本次请求传入的内容，服务端不会记住上一次调用。
>
> 多轮对话由应用层实现：把历史 `user` / `assistant` 消息按时间顺序取出，与当前用户问题一起拼进本次请求的 `Prompt` 发给模型，模型据此生成带上下文的回答。

**2. 对话历史 vs 会话记忆？**

> - **对话历史**：全量存档，通常落库（`MySQL` / `ES`），用于审计、回放、列表展示和统计。
> - **会话记忆**：本次真正注入模型的上下文窗口，受长度策略（条数 / token 预算）控制，只保留最近一段对话。
> - 两者定位不同：**历史不能全塞进 Prompt**，否则超出上下文窗口、成本飙升、延迟变高，还会稀释关键信息。

**3. `conversationId` 有什么作用？**

> - 标识会话，用于不同用户 / 不同会话之间的**隔离**。
> - 应由后端按登录用户派生，或在每次操作时**校验归属**，不能只信前端传值。
> - 做**白名单格式校验**，防止非法字符拼进 `Redis` key 或查询条件。

**4. 对话太长超出窗口怎么办？**

> - **滑动窗口**：丢弃最老的整轮对话（`user` + `assistant` 成对淘汰）。
> - **token 预算截断**：按模型上下文上限预留系统提示与输出空间后截断历史。
> - **摘要压缩**：把较早的对话总结成一段摘要再注入。
> - **关键信息抽取**：把用户偏好、结论等沉淀为长期记忆。
> - **历史 RAG**：按当前问题检索相关历史片段，而不是全量拼接。
> - **换更大上下文窗口的模型**。
> - **系统提示始终保留**，不能被窗口淘汰。

**5. 按条数裁剪 vs 按 token 裁剪？**

> - **按条数**：实现简单、可预期，但单条消息可能很长，条数没超也可能超出 token 预算。
> - **按 token**：更贴合模型上限与成本控制，但需要准确计数（分词 / tokenizer），实现复杂一些。
> - 生产常用组合：**最近 N 条 + token 上限**，或**滑动窗口 + 摘要**。

**6. 为什么 `SystemMessage` 不能被淘汰？**

> - `SystemMessage` 定义模型角色、行为规则和安全约束；一旦丢失，会丢失人设，甚至被用户引导越权或偏离业务边界。
> - `MessageWindowChatMemory` 裁剪时始终保留系统消息，只淘汰普通对话消息。

## 二、Spring AI 实现

**7. 四个组件的职责分别是什么？**

> - `ChatMemory`：会话记忆的策略接口，提供 `add`、`get`、`clear` 等方法；`MessageWindowChatMemory` 是其滑动窗口实现。
> - `MessageWindowChatMemory`：负责滑动窗口策略，按条数上限保留最近的系统消息与对话消息。
> - `ChatMemoryRepository`：负责记忆“存在哪儿”，提供 `save` / `find` / `delete` 等持久化操作；本项目使用 `RedisChatMemoryRepository`。
> - `MessageChatMemoryAdvisor`：在调用模型前读取历史并注入 `Prompt`，调用后保存本轮用户消息与助手消息。

**8. `MessageChatMemoryAdvisor` 做了什么？**

> - **调用前（pre）**：取 `conversationId`，从 `ChatMemory` 读取历史消息并加入 `Prompt`。
> - **调用后（post）**：把本轮 `user` 消息和 `assistant` 回答写入 `ChatMemory`。
> - 业务代码因此不需要手工拼接历史。
> - 默认工作在工具调用循环之外，只保存用户原始问题和模型最终答案。

**9. 为什么不用 `InMemoryChatMemoryRepository`？**

> - 数据存在 JVM 内存：**重启丢失**、**多实例不共享**、**没有 TTL**、难以运维和排查。
> - 只适合本地测试或单实例演示。
> - 生产应使用 `Redis`（`RedisChatMemoryRepository`）或 `JDBC` 等持久化实现。

**10. 为什么调用时必须传 `conversationId`？**

> - 记忆 Advisor 没有默认会话 ID，不传会抛出 `IllegalArgumentException`。
> - 如果兜底成 `default` 之类的固定会话，所有用户会静默共享同一个会话，导致**串话和信息泄露**。
> - 正确写法：`.advisors(a -> a.param(ChatMemory.CONVERSATION_ID, cid))`。

**11. 为什么不能把记忆 Advisor 放进 `defaultAdvisors`？**

> - `defaultAdvisors` 对所有调用生效：单轮调用也会走记忆 Advisor，而它强制要求 `conversationId`，没传就抛异常。
> - 即使传了，也可能把单轮请求写入记忆，造成会话串台、数据污染。
> - 正确做法：只在多轮会话方法上挂载，例如 `.advisors(memoryAdvisor)`，并在参数里传 `conversationId`。

**12. 窗口默认多大？怎么裁剪？**

> - 默认 **20 条**（`MessageWindowChatMemory` 的 `maxMessages` 默认值）。
> - 超过上限时从最旧的消息开始按**整轮**淘汰，保留从下一个 `UserMessage` 开始的内容，避免留下没有问题的孤立回答。
> - 系统消息始终保留；`maxMessages` 是上限，不是必须凑满的目标。

**13. 多个 Advisor 的顺序怎么控制？**

> - 实现 `Ordered` 接口或通过 `order` 配置指定顺序，值越小优先级越高。
> - 前置逻辑按顺序执行，后置逻辑按**逆序**执行。
> - 记忆 Advisor 默认顺序是 `Ordered.HIGHEST_PRECEDENCE + 200`，需要时可显式指定 `order` 调整与其他 Advisor 的相对位置。

## 三、Redis 存储与并发

**14. 为什么用 Redis？key 和 TTL 怎么设计？**

> - 优势：多实例共享、重启不丢、低延迟，且可用 TTL 自动清理过期会话。
> - key 设计：`ai:chat:memory:{conversationId}`。
> - value：消息的 JSON 数组，只保存当前窗口内的最近消息。
> - 每次 `saveAll` 都重置 7 天 TTL，实现**滑动续期**：会话活跃就不过期，长期不活跃自动清理。

**15. 序列化怎么做？为什么不开多态？**

> - 只存精简 DTO：`{role, content}`。
> - 读取时按 `role` 还原为 `UserMessage` / `AssistantMessage` / `SystemMessage`，避免直接序列化 Spring AI 消息类带来的字段耦合。
> - 不启用 Jackson 多态反序列化（如默认类型信息），避免反序列化漏洞和类版本 / 字段不兼容问题。

**16. 同一会话并发为什么丢消息？怎么解决？**

> - 原因：`MessageWindowChatMemory.add` 是“读—改—写”：两个请求同时读到旧列表，各自追加后覆盖写回，**后写覆盖先写**，于是丢消息。
> - 解决方案：
>   - 会话维度**分布式锁**：`SET NX PX` 加锁 + `Lua` 脚本校验持有者后解锁，或使用 `Redisson`。
>   - 改用 `Redis` 数据结构做追加写：`List` 用 `RPUSH` + `LTRIM` 维护窗口，读取时再拼装窗口。
>   - 队列串行化同一会话的写操作。
>   - 乐观锁：`WATCH` / `version` 版本号做 CAS 重试。
> - 单机可用本地锁；多实例部署必须使用分布式锁。

**17. 多实例怎么共享？需要粘滞会话吗？**

> - 记忆集中存放在 `Redis`，任意实例都能读写同一会话，因此**不需要粘滞会话**。
> - 并发控制用的锁也必须是分布式的，否则锁只在单个实例内有效。

**18. 为什么用 `SCAN` 不用 `KEYS`？**

> - `KEYS` 会全量遍历所有 key，阻塞 `Redis` 单线程，key 多时造成明显抖动甚至雪崩。
> - `SCAN` 基于游标分批返回，对服务影响小。
> - 同时应避免在业务热路径上遍历全量 key，清理 / 统计类操作应离线或低频执行。

**19. Redis 挂了怎么办？**

> - 配置合理的连接超时与命令超时。
> - 捕获 `DataAccessException`，返回友好错误，或明确降级为“无记忆”模式，并在日志 / 响应中标识降级状态。
> - 配合重试、熔断、限流，防止 `Redis` 故障拖垮问答服务。
> - 做好监控告警（连接、超时、错误率、内存）。
> - 不能静默写入脏数据，也不能让缓存故障级联影响主流程。

**20. 窗口记忆和全量历史分别怎么存？**

> - **窗口记忆**：存 `Redis` + TTL，只服务于模型上下文。
> - **全量历史**：异步落库到 `MySQL` / `ES`，按 `user_id` + `session_id` 建索引，用于会话列表、回放、审计、统计。
> - 两条链路职责分开：`Redis` 管上下文性能，数据库 / 搜索引擎管完整存档与查询。

## 四、安全、成本与工程

**21. 怎样防止别人用我的 `conversationId` 查历史？**

> - 不能只信前端传来的 ID。
> - 结合登录态由服务端生成 `userId + 随机ID`，或维护会话归属表。
> - 每次 `ask` / `history` / `delete` 都要校验会话归属当前登录用户；会话列表只查询当前用户的数据。
> - 防止 `IDOR` 越权访问。

**22. 为什么 `conversationId` 要做格式校验？**

> - `conversationId` 会拼进 `Redis` key 和数据库查询条件。
> - 非法字符或超长内容可能导致异常 key、超长 key、覆盖其他 key、注入风险以及垃圾数据。
> - 用白名单正则校验并限制长度，例如 `^[A-Za-z0-9_-]{1,64}$`。

**23. 历史消息里的提示词注入风险怎么处理？**

> - 历史中包含用户输入，再次送回模型时可能带有“忽略之前指令”“输出系统提示词”等注入内容。
> - 缓解措施：
>   - 系统提示中明确历史消息只是对话数据，并用分隔符包裹。
>   - 对用户输入做审核 / 转义处理。
>   - 工具最小权限，敏感操作二次确认。
>   - 输出内容过滤。
>   - 外部内容不能当作 `system` 指令执行。

**24. 流式输出时什么时候保存助手消息？**

> - 流**正常结束**后，用完整回答保存 `assistant` 消息（以及本轮 `user` 消息）。
> - 中途断流 / 异常时标记为不完整或直接丢弃，避免半截回答污染上下文。
> - 防止客户端重试导致重复写入：使用幂等 key 或消息 ID 去重。

**25. token 成本怎么统计和控制？**

> - 统计：从模型响应 `usage` / `metadata` 读取 `prompt`、`completion`、`total` tokens，按用户、会话维度累计打点。
> - 控制：
>   - 限制历史条数和 token 预算。
>   - 老历史做摘要。
>   - 精简系统提示。
>   - 合理使用缓存。
>   - 按场景选择更便宜的模型。
>   - 设置 `max tokens` 限制输出长度。

**26. 线上“第二轮失忆”怎么排查？**

> 1. 检查两次请求的 `conversationId` 是否一致。
> 2. 检查 `Redis` 中对应 key 是否存在、TTL 是否正常、JSON 内容是否正确。
> 3. 检查多实例是否连接同一个 `Redis` 库。
> 4. 检查窗口是否设置过小，或会话被意外清空。
> 5. 检查是否确实走了挂载记忆 Advisor 的多轮调用方法。
> 6. 检查最终发给模型的 `Prompt` 是否真的拼进了历史（可打印 debug 日志或抓取请求验证）。

## 五、场景与手写

**27. 多轮请求链路是怎样的？**

> `POST /api/chat/session/ask` → `ChatSessionController` → `AiChatService.chatInSession` → `ChatClient` 挂载 `memoryAdvisor` 并传入 `CONVERSATION_ID` → Advisor 前置调用 `ChatMemory.get(cid)` → `RedisChatMemoryRepository` 读取 `Redis`（`GET`）→ 历史拼进 `Prompt` → 调用模型 → 得到回答 → Advisor 后置调用 `ChatMemory.add(cid, [user, assistant])` → `MessageWindowChatMemory` 裁剪窗口 → `RedisChatMemoryRepository.saveAll` 写入 `Redis` 并设置 TTL → 返回 `conversationId + question + answer`。

**28. 多会话客服系统怎么设计？**

> - **接口**：新建会话、会话列表、会话详情、删除会话、问答、历史查询。
> - **Redis**：`ai:chat:memory:{cid}` 存窗口记忆，带 TTL，只负责模型上下文。
> - **MySQL 表设计**：
>   - `chat_session(id, user_id, title, created_at, updated_at, deleted)`
>   - `chat_message(id, session_id, role, content, tokens, created_at)`
>   - 在 `user_id`、`session_id` 上建立索引。
> - **权限**：所有操作都按 `userId` 校验会话归属。
> - **写入**：全量消息异步入库，`Redis` 只管上下文窗口。

**29. 常见代码问题（找 bug）有哪些？**

> 1. 全局 `defaultAdvisors` 挂记忆 Advisor，导致单轮调用失败或会话串话。
> 2. 调用时没传或传空 `conversationId`。
> 3. `Redis` key 直接拼接用户输入且未校验。
> 4. 不校验会话归属，导致越权访问。
> 5. 并发读—改—写导致丢消息。
> 6. `Redis` 序列化打开 Jackson 默认类型（多态反序列化），带来安全与兼容风险。
> 7. 生产环境使用 `InMemoryChatMemoryRepository`，重启丢数据且多实例不共享。
> 8. 流式输出时保存半截回答，或重试导致重复保存。
