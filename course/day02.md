# Day 2 · RuntimeContext vs AgentState

> 日期：2026-12-09　预计 75 分钟
> 前置：D1 已跑通（能记住上一轮）
> 目标：**学完能不看笔记，向别人讲清这两者为什么必须分开**

---

# 第一部分：30 秒看懂全篇

如果只记住一句话：

> **`RuntimeContext` 是「这一次请求的便签」，`AgentState` 是「这个会话的日记本」。**

| | `RuntimeContext`（便签） | `AgentState`（日记本） |
| --- | --- | --- |
| 活多久 | 一次 `call`，几秒 | 跨请求、跨进程，几天 |
| 谁写 | **你**写 | **框架**写 |
| 存哪里 | 内存，用完就丢 | 硬盘（`agent_state.json`） |
| 放什么 | 这次是谁在问、租户、traceId | 聊过什么、压缩摘要、权限规则 |

**接下来 7 个小节，就是为了让你真正"懂"这张表，而不是背下来。**

---

# 第二部分：为什么不能只有一个？（理解的关键）

先别急着看 API。先想一个问题：

**如果只允许有一个容器，会出什么事？**

## 场景：你在做一个客服系统

用户问：「我的订单到哪了？」

系统内部要处理两件事：

```
件事 A：这次请求带了什么？
  - 用户 id 是 1001
  - 租户是 "天猫店"
  - traceId 是 "abc-123"（用于排查问题）
  → 这次请求结束，这些就不需要了

件事 B：这个用户之前聊过什么？
  - 「我上周买了个杯子」
  - 「客服说过 3 天内发货」
  → 下次用户再来，必须还记得
```

## 如果塞进一个容器，会撞两个墙

**第一堵墙：清理时机冲突**

```
A 类信息应该立刻清掉，否则内存爆炸
B 类信息必须长期保留，清了就是 bug
```

一个容器只有一种清理策略 → 要么内存泄漏，要么丢记忆。

**第二堵墙：谁有权改冲突**

```
A 类信息是你（业务代码）写入的，框架不该动
B 类信息是框架维护的（存对话、存摘要），你不该动
```

放一起，就会出现 D1 你已经见过的事故类型：**用户改了人格文件，把框架状态搞崩了**。

## 所以必须拆开

```
RuntimeContext → 只活一次请求，你自己管
AgentState     → 长期存活，框架管
```

> **小结**：这一节解释了"为什么"。记住两个词：**清理时机**、**修改权限**。这两个矛盾，是拆成两个容器的根本原因。

---

# 第三部分：`RuntimeContext` 详解

## 3.1 它是什么

**你**在每次调用前创建的「请求便签」。

```java
RuntimeContext ctx = RuntimeContext.builder()
        .userId("alice")            // 谁在问
        .sessionId("s-001")         // 哪一段对话
        .put(OrderQuery.class, new OrderQuery("SO-2024-001"))  // 业务对象
        .build();

agent.call(new UserMessage("我的订单到哪了？"), ctx);
```

## 3.2 三个要点

**要点 1：它不会被保存到硬盘**

`call` 结束，这个对象就被垃圾回收了。下次请求你得重新 `build()`。

**验证方法**（D2 代码里的实验 A）：

```java
// 第一次请求
RuntimeContext ctx1 = RuntimeContext.builder()
        .userId("alice").sessionId("s")
        .put(String.class, "hello")   // 塞一个对象
        .build();

// 第二次请求（重新 build）
RuntimeContext ctx2 = RuntimeContext.builder()
        .userId("alice").sessionId("s")
        .build();

ctx2.get(String.class)  // → null，拿不到上次的！
```

**要点 2：`put(Class, obj)` 用类型当 key**

```java
ctx.put(OrderQuery.class, query);       // Class 就是 key
ctx.get(OrderQuery.class);             // 用类型取
```

所以**同类型只能存一个**。第二次 put 会覆盖：

```java
ctx.put(Note.class, new Note("第一条"));
ctx.put(Note.class, new Note("第二条"));   // 覆盖了！
ctx.get(Note.class);  // → "第二条"
```

**想存多个同类型的，要带名字**：

```java
ctx.put("note-1", Note.class, new Note("第一条"));
ctx.put("note-2", Note.class, new Note("第二条"));   // 共存
```

**要点 3：它也能被 tool 读到（这是它的最大价值）**

D5 会详细讲。简单说：tool 方法里没有 `@ToolParam` 的参数，框架会从 `RuntimeContext` 里按类型注入。

```java
@Tool(name = "queryOrder")
public String queryOrder(
        @ToolParam(name="orderId") String orderId,  // 模型提供
        TenantInfo tenant) {                        // ← 从这里注入，模型看不见
    ...
}
```

**这意味着：你能安全地把「当前用户是谁」传给 tool，而不用写进 prompt。** 这比在 prompt 里塞用户 id 安全一个数量级。

## 3.3 小结

| 问题 | 答案 |
| --- | --- |
| 谁创建？ | 你，每次 `call` 前 |
| 存哪里？ | 内存，不落盘 |
| 放什么？ | 谁在问、租户、traceId、业务对象 |
| 最典型用途？ | 给 tool 注入上下文 |

---

# 第四部分：`AgentState` 详解（重点）

## 4.1 先看真实的文件

我不想让你背字段名。我们直接看 D1 跑出来的真实文件：

```
C:\Users\xcc\.agentscope\state\note-taker\alice\jdk21-session\agent_state.json
```

**它的结构是这样**（我用 D1 的真实数据整理过）：

```json
{
  "session_id": "jdk21-session",
  "user_id": "alice",
  "summary": "",
  "cur_iter": 0,
  "shutdown_interrupted": false,
  "reply_id": "...",
  "context": [
     18 条消息
  ],
  "permission_context": {...},
  "tool_context": {...},
  "tasks_context": {...},
  "plan_mode_context": {...}
}
```

## 4.2 关键发现：`context` 里就是那 18 条对话

这是**今天最重要的一页**。我把 D1 那个文件里的 `context` 展开给你看：

```
[ 1] USER      我叫天宇，今天准备一个关于 ReAct 的技术分享。
[ 2] ASSISTANT 已记下：你叫天宇，今天要准备 ReAct 技术分享。
[ 3] TOOL      tool_result
[ 4] ASSISTANT 需要我帮你梳理 ReAct 的分享大纲或讲义要点吗？
[ 5] USER      我叫什么？我今天要干什么？
[ 6] ASSISTANT 你叫天宇；今天你要准备一个关于 ReAct 的技术分享。
[ 7] USER      我叫天宇，今天准备一个关于 ReAct 的技术分享。
[ 8] ASSISTANT 已记住：天宇，今天准备 ReAct 技术分享。
...
[18] ASSISTANT 你叫天宇；今天你要准备一个关于 ReAct 的技术分享。
```

**现在你应该能回答 D1 那个疑问了：**

> 为什么我注释掉第一轮，第二轮还能答出"你叫天宇"？

**因为答案不在模型里，在这个文件的 `context` 数组里。** 程序启动时从磁盘读回这 18 条，一起发给模型，模型"看到"了第 1 条，所以知道。

> **这不是"AI 记住了"，是"程序把历史重新发了一遍"。** 这句话值一整个课程。

## 4.3 完整字段表

| 字段（JSON 里） | 类型 | 作用 | 你什么时候会碰 |
| --- | --- | --- | --- |
| `session_id` | String | 槽位坐标之一 | 天天见，但别手改 |
| `user_id` | String | 槽位坐标之一 | 同上 |
| **`context`** | List\<Msg\> | **对话历史 —— 记忆的本体** | 理解压缩、上下文长度时 |
| `summary` | String | 压缩后的摘要 | D12 讲压缩 |
| `cur_iter` | int | ReAct 循环第几轮 | 调试死循环时 |
| `reply_id` | String | 当前回复 id | D6 讲 HITL 审批时 |
| `shutdown_interrupted` | boolean | 是否被优雅关闭打断 | D18 讲优雅关闭 |
| `permission_context` | 对象 | 权限规则（哪些工具允许） | D6 |
| `tool_context` | 对象 | 工具执行状态 | D5 |
| `tasks_context` | 对象 | 任务列表 | 选学 |
| `plan_mode_context` | 对象 | Plan Mode 状态 | D19 |

**注意两件事：**

1. **没有 Map 字段** —— 你塞不进自定义对象。想传租户？只能进 `RuntimeContext`。
2. **`user_id` / `session_id` 也在 state 里** —— 说明它们不只是"索引"，是"这个状态属于谁"的声明。

## 4.4 落盘结构：三级目录

```
%USERPROFILE%\.agentscope\state\
└── note-taker\           ← ① agentId（agent 的名字）
    └── alice\            ← ② userId
        └── jdk21-session\
            └── agent_state.json   ← ③ sessionId
```

所以完整槽位是**三元组**：`(agentId, userId, sessionId)`。

**指南说是二元组，是错的。** 我反编译验证过。

## 4.5 小结

| 问题 | 答案 |
| --- | --- |
| 谁创建？ | 框架，从 `AgentStateStore` 读出来 |
| 存哪里？ | 硬盘，`agent_state.json` |
| 核心字段？ | `context`（对话历史） |
| 最大误解？ | 以为模型"记住"了，其实是历史被重发 |

---

# 第五部分：两者对比（核心表）

这张表值得抄下来：

| 维度 | `RuntimeContext` | `AgentState` |
| --- | --- | --- |
| **生命周期** | 一次 `call`（秒级） | 跨请求、跨进程（天级） |
| **谁创建** | 你的业务代码 | 框架（`AgentStateStore`） |
| **存哪里** | 内存 | 硬盘 JSON |
| **会落盘吗** | ❌ 不会 | ✅ 会 |
| **能塞自定义对象吗** | ✅ `put(Class, obj)` | ❌ 字段固定 |
| **谁来改** | 你 | 框架 |
| **核心内容** | userId / sessionId / 租户 / traceId / 业务对象 | 对话历史 / 摘要 / 权限 / 工具状态 |
| **放错的后果** | 用 `AgentState` 传租户 → 框架不认 | 用 `RuntimeContext` 存历史 → 下次请求全丢 |

**一句话记忆法：**

```
便签（RuntimeContext）→ 一次请求用完就扔
日记本（AgentState） → 长期保存，只能框架写
```

---

# 第六部分：三个动词（`call` / `stream` / `observe`）

D1 只用了 `call`，今天补齐另外两个。

## 6.1 `call` —— 跑完整循环，只要最终答案

```java
Msg reply = agent.call(List.of(new UserMessage("...")), ctx).block();
```

**用在哪**：后台任务、批处理、不需要中间过程。

## 6.2 `stream` —— 逐事件流出

```java
Flux<Event> events = agent.stream(
        List.of(new UserMessage("...")),
        StreamOptions.builder()
                .eventTypes(EventType.REASONING, EventType.AGENT_RESULT)
                .incremental(true)      // ← 增量模式，做打字机效果
                .build()
);

events.subscribe(e -> System.out.println("[" + e.getType() + "] " + e.getMessage()));
```

**用在哪**：任何有 UI 的场景。用户要看到"正在想…正在调工具…"

## 6.3 `observe` —— 只写进上下文，不触发推理

```java
agent.observe(new UserMessage("记住：我刚才说的是数到 99。")).block();
```

**和 `call` 的区别**：

```
call     → 我把话说给你，你回我一句
observe  → 我把话塞进你的日记本，但不要你当场回答
```

**用在哪**：多 agent 协作。D13 讲子 agent 时，主 agent 就是靠 `observe` 把子 agent 的结果放进自己上下文。

## 6.4 ⚠️ 重要：其实有**两套**事件系统

我在 D2 第一版这里写错了，说「指南的 `streamEvents` 和 32 种事件是错的」。**这个判断是错的。**

真相是：`stream()` 和 `streamEvents()` **两个都在**，粒度不同。

| | 细粒度 | 粗粒度 |
| --- | --- | --- |
| 方法 | **`streamEvents(...)`** | **`stream(msgs, opts)`** |
| 返回 | `Flux<AgentEvent>` | `Flux<Event>` |
| 枚举 | `io.agentscope.core.event.AgentEventType` | `io.agentscope.core.agent.EventType` |
| 数量 | **31 种** | **6 种** |
| 声明在 | `ReActAgent` / `HarnessAgent`（具体类） | `StreamableAgent`（接口） |
| 典型用途 | 打字机效果、工具调用过程、HITL | 只要「在思考 / 出结果」 |

**所以指南说的「32 种类型化事件」基本是对的**（实际 31 种），`TEXT_BLOCK_DELTA` 也**确实存在**。

**我为什么判断错了**：我只在 `StreamableAgent` 接口上找到 `stream()`，看到 `EventType` 只有 6 个就下了结论，没去翻 `ReActAgent` 和 `HarnessAgent` 的具体方法。

> **这是今天最值钱的一条教训**：
> 「我在 A 处没找到」不等于「不存在」。**接口上没有，具体类可能加。**
> 下结论前要把整个继承链 + 具体类都扫一遍。

### 两套怎么选

```java
// 粗粒度：只要「思考中 / 出结果」两类，代码简单
agent.stream(msgs, StreamOptions.builder()
        .eventTypes(EventType.REASONING, EventType.AGENT_RESULT)
        .incremental(true)
        .build())

// 细粒度：打字机、工具过程、HITL，全都要
agent.streamEvents(new UserMessage("..."), ctx)   // Flux<AgentEvent>
     .doOnNext(e -> switch (e) {                   // JDK 21 模式匹配
         case TextBlockDeltaEvent t -> System.out.print(t.getDelta());
         case ToolCallStartEvent t  -> System.out.print("\n[工具] " + t.getToolCallName());
         default -> {}
     })
```

**D3 会专门讲细粒度这套**（`streamEvents` + switch 模式匹配）。

### 粗粒度的 6 个 `EventType`

```
REASONING      模型思考（含文本增量）
TOOL_RESULT    工具执行结果
HINT           系统提示
AGENT_RESULT   agent 最终结果
SUMMARY        压缩摘要
ALL            全订阅
```

**另外**：`eventTypes(...)` 是 **varargs**，写 `.eventTypes(Set.of(a,b))` 编译不过，要写成 `.eventTypes(a, b)`。

## 6.5 小结

| 动词 | 一句话 | 典型场景 |
| --- | --- | --- |
| `call` | 跑完，只要结果 | 后台任务 |
| `stream` | 逐事件流出 | 有 UI |
| `observe` | 只记录，不推理 | 多 agent 协作 |

---

# 第七部分：JDK 21 落点 —— `var` 的边界

## 7.1 一句话原则

> **`var` 是让「读代码的人」省事的，不是让「写代码的人」省事的。**

判断标准只有一条：**右边写完之后，读代码的人能不能一眼看出类型？**

## 7.2 ✅ 该用

```java
var ctx = RuntimeContext.builder().userId("alice").sessionId("s").build();  // 类型在名字里
var msgs = List.of(new UserMessage("hi"));                                  // new 写清楚了
var path = Path.of("/tmp/x");
```

## 7.3 ❌ 不该用（三个真实陷阱）

**陷阱 1：泛型工厂**

```java
var list = Collections.emptyList();          // ❌ 推成 List<Object>
List<String> list = Collections.emptyList(); // ✅ 必须显式
```

**陷阱 2：数字字面量**

```java
var count = 0;                 // int，不是 long
var big = 3000000000;          // ❌ 编译错（超 int 范围）
var big = 3000000000L;         // ✅
```

**陷阱 3：方法返回值类型不明显**

```java
var result = someService.query(param);   // ❌ 读的人得跳进去才知道
```

## 7.4 今天代码里踩到的坑

我原先把 `var` 那段写成了：

```java
var agent = HarnessAgent.builder()
        .name("t")
        .model("deepseek:deepseek-chat")   // ← 这一行就抛异常！
        .build();
```

**没 key 直接报错**：`Failed to create model for id: deepseek:deepseek-chat`

**原因**：`.model(String)` **不是纯 setter**，它立刻去解析并创建模型对象。

> **教训**：**builder 链不等于「只组装」**。有些 setter 有副作用。写单元测试时尤其要注意。

---

# 第八部分：一页纸总结

## 8.1 概念总结

```
┌─────────────────────────────────────────────────────┐
│  RuntimeContext（便签）                              │
│  · 一次 call，秒级                                   │
│  · 你创建，你写                                      │
│  · 不落盘                                            │
│  · 用途：告诉框架"这次是谁在问" + 给 tool 注入上下文  │
└─────────────────────────────────────────────────────┘
                        ↓ 传给
┌─────────────────────────────────────────────────────┐
│  Agent（单例，无状态）                                │
│  靠 (agentId, userId, sessionId) 三元组定位状态槽位   │
└─────────────────────────────────────────────────────┘
                        ↓ 读写
┌─────────────────────────────────────────────────────┐
│  AgentState（日记本）                                │
│  · 跨请求、跨进程                                     │
│  · 框架维护                                          │
│  · 落盘 agent_state.json                             │
│  · 核心字段 context = List<Msg> = 记忆的本体          │
└─────────────────────────────────────────────────────┘
```

## 8.2 三条必须记住的

1. **两个容器的根本区别**：生命周期不同（秒 vs 天）+ 修改权限不同（你 vs 框架）
2. **"记住"的真相**：不是模型记住了，是 `context` 里的历史被重新发给模型
3. **槽位是三元组**：`(agentId, userId, sessionId)`，换任何一个就是新记忆

## 8.3 一个类比收尾

```
RuntimeContext = 你去银行办事时填的那张号单
                 （办完就扔，上面写着"你要办什么"）

AgentState     = 你在银行的开户档案
                 （一直留着，记录你所有交易）

Agent          = 银行柜员（一个柜员服务所有人，看号单和档案办事）
```

---

# 第九部分：动手验证

## 9.1 跑不需要 key 的断言（18 项）

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
. .\tools\check-env.ps1
cd code\day02-context-state
mvn -q compile exec:java "-Dexec.mainClass=course.day02.ContextVsState"
```

**预期输出：**

```
=== Day 2 · RuntimeContext vs AgentState ===

--- 实验 A：RuntimeContext 是「一次性」的 ---
  ✅ ctx 里能拿回刚 put 的对象
  ✅ 新 ctx 拿不到上次 put 的对象（不跨请求）
  ...

--- 实验 B：AgentState 是「持久」的 ---
  ✅ state 落盘后能读回
  ✅ summary 保住了
  ...

--- 实验 C：槽位是 (userId, sessionId) 这一对 ---
  ✅ 同 userId 同 sessionId → 同一槽位
  ...

=== 结果：18 通过，0 失败 ===
```

## 9.2 亲自打开那个文件（重要）

```powershell
notepad "$env:USERPROFILE\.agentscope\state\note-taker\alice\jdk21-session\agent_state.json"
```

**找到 `context` 数组，数一数有几条。** 然后对照第四部分那张表，理解为什么它能"记住"。

## 9.3 配了 key 再跑三个动词

```powershell
mvn -q exec:java "-Dexec.mainClass=course.day02.ThreeVerbs"
```

---

# 第十部分：自测（答不出就回去看对应章节）

## 概念（第二部分、第五部分）

1. 为什么不能只有一个容器？说出**两个矛盾**。
2. `RuntimeContext` 和 `AgentState` 的核心区别，用**一句话**说。
3. 我把「租户 ID」放进 `AgentState` 会怎样？为什么不行？

## AgentState（第四部分）

4. `context` 字段是什么类型？它和"记住上一轮"什么关系？
5. agent 真的"记住"了吗？用你自己的话说清真相。
6. 落盘是几级目录？分别是什么？
7. 说出 `AgentState` 里 5 个字段名。

## 三个动词（第六部分）

8. `call` 和 `stream` 的区别？有 UI 用哪个？
9. `observe` 为什么不能被 `call` 代替？
10. `EventType` 有几个值？分别是什么？

## JDK 21（第七部分）

11. `var list = Collections.emptyList()` 推成什么类型？为什么危险？
12. `var count = 0` 是什么类型？
13. 判断"该不该用 var"的标准是哪一句？

---

# 第十部分之二：自测答案（先自己答，答完再对）

> ⚠️ 别先看答案。先口头答一遍，再对照。**答错的地方才是你真正的收获。**

## 概念

### 1. 为什么不能只有一个容器？说出两个矛盾。

**矛盾一：清理时机冲突**

- 「这次请求带了什么 traceId / 租户」→ 几毫秒后就没用了，必须立刻丢，否则内存漏
- 「用户上一轮说了什么」→ 要活到下次请求，甚至跨进程重启

一个容器只有一种清理策略，必然二选一：要么内存泄漏，要么丢记忆。

**矛盾二：修改权限冲突**

- 请求上下文是**你**写的，框架不该动
- 会话状态是**框架**维护的（存对话、存摘要、存权限），你不该动

放一起，就会出现 D1 那种事故类型：用户手改人格文件，把框架状态搞崩。

> 记忆钩子：**生命周期**（秒 vs 天）+ **修改权限**（你 vs 框架）。

---

### 2. `RuntimeContext` 和 `AgentState` 的核心区别，用一句话说。

**`RuntimeContext` 是「这一次请求的便签」，`AgentState` 是「这个会话的日记本」。**

或者更工程化：

> `RuntimeContext` 是请求作用域的 ThreadLocal 替代品，`AgentState` 是会话作用域的数据库。

---

### 3. 我把「租户 ID」放进 `AgentState` 会怎样？为什么不行？

**放不进去 —— 不是不推荐，是根本没有地方放。**

我反编译过 `AgentState`，它的字段是**固定**的 11 个：

```java
sessionId, userId, summary, context, replyId, curIter,
shutdownInterrupted, permissionContext, toolContext,
tasksContext, planModeContext
```

**没有任何 `Map` 类型字段。** 你想 `put("tenantId", ...)` 连方法都没有。

**更深一层原因**：`AgentState` 是框架自己序列化/反序列化的，如果允许业务方塞任意对象，框架就无法保证跨版本兼容、也无法保证反序列化安全。

**正确的做法**：

```java
RuntimeContext ctx = RuntimeContext.builder()
        .userId("alice")
        .sessionId("s1")
        .put(TenantInfo.class, new TenantInfo("t-001"))   // ← 放这里
        .build();
```

然后 tool 里不带 `@ToolParam` 的参数就能按类型注入（D5 详讲）。

---

## AgentState

### 4. `context` 字段是什么类型？它和"记住上一轮"什么关系？

类型是 **`List<Msg>`**。

`Msg` 就是一条消息，有 `role`（USER / ASSISTANT / TOOL）、`content`（一组 ContentBlock）、`metadata`。

**关系就是全部关系** —— D1 那个「第二轮还记得天宇」的实验，本质是 `context` 里还留着第一轮的 `Msg`。

我实际打开过 D1 生成的 `agent_state.json`，`context` 里有 **18 条**：

```
[ 1] USER      我叫天宇，今天准备一个关于 ReAct 的技术分享。
[ 2] ASSISTANT 已记下：你叫天宇，今天要准备 ReAct 技术分享。
...
[18] ASSISTANT 你叫天宇；今天你要准备一个关于 ReAct 的技术分享。
```

---

### 5. agent 真的"记住"了吗？用你自己的话说清真相。

**没有「记住」这回事。是程序把历史重新发了一遍。**

每次 `call` 的真实流程：

```
1. 从 agent_state.json 读出 context（那 18 条 Msg）
2. 把这 18 条 + 这次的新消息，一起塞进 HTTP 请求发给模型
3. 模型从「输入」里看到第 1 条，所以"知道"你叫天宇
4. 模型本身是无状态的，两次请求之间什么都不记得
```

**这句话值一整节课：**

> 不是「AI 记住了」，是「程序把历史重新发了一遍」。

**推论**：`context` 越长，每次请求的 token 越多、越贵、越慢。这就是为什么需要压缩（D12 讲）、为什么有 `summary` 字段。

---

### 6. 落盘是几级目录？分别是什么？

**三级**（我实测的）：

```
%USERPROFILE%\.agentscope\state\
└── note-taker\                     ← ① agentId（agent 的名字）
    └── alice\                      ← ② userId
        └── jdk21-session\
            └── agent_state.json    ← ③ sessionId.json
```

所以完整槽位是**三元组** `(agentId, userId, sessionId)`，不是指南说的二元组。

> ⚠️ 顺带一个实测到的坑：`store.listSessionIds(agentId)` 这个方法名骗人 —— 它返回的是**一级子目录名（userId 列表）**，不是 sessionId 列表。

---

### 7. 说出 `AgentState` 里 5 个字段名。

任选五个（全 11 个如下）：

| 字段 | 作用 |
| --- | --- |
| `sessionId` / `userId` | 槽位坐标 |
| **`context`** | **对话历史，记忆本体** |
| `summary` | 压缩后的摘要 |
| `curIter` | ReAct 循环第几轮 |
| `replyId` | 当前回复 id（HITL 恢复用） |
| `shutdownInterrupted` | 是否被优雅关闭打断 |
| `permissionContext` | 权限规则 |
| `toolContext` | 工具执行状态 |
| `tasksContext` | 任务列表 |
| `planModeContext` | Plan Mode 状态 |

> 记忆钩子：**坐标 2 个 + 内容 2 个（context/summary）+ 控制 3 个（curIter/replyId/shutdownInterrupted）+ 扩展 4 个。**

---

## 三个动词

### 8. `call` 和 `stream` 的区别？有 UI 用哪个？

| | `call` | `stream` |
| --- | --- | --- |
| 返回 | `Mono<Msg>`（一个最终结果） | `Flux<Event>`（一串事件） |
| 过程可见吗 | ❌ 不可见，等它跑完 | ✅ 逐事件流出 |
| 中途能取消吗 | 要另外拿 `AgentRun` 句柄 | 可以配合 `RunControl` 取消 |

**有 UI 一定用 `stream`。** 用户要看到「正在想…正在调工具…」而不是盯着转圈。

```java
Flux<Event> events = agent.stream(
        List.of(new UserMessage("...")),
        StreamOptions.builder()
                .eventTypes(EventType.REASONING, EventType.AGENT_RESULT)
                .incremental(true)      // ← 打字机效果靠这个
                .build()
);
```

---

### 9. `observe` 为什么不能被 `call` 代替？

因为 **`call` 会让模型产生回复，`observe` 不会**。

```
call     → 我把话说给你，你回我一句（会消耗 token、会产生 Msg）
observe  → 我把话塞进你的日记本，但不要你当场回答
```

**为什么需要它**：多 agent 协作时，A 需要让 B「知道」某件事，但不希望 B 立刻插话。

D13 讲子 agent 时会看到：主 agent 用 `observe` 把子 agent 的结果放进自己的 `context`，这样下一轮 `call` 时它「看到了」但没被打断过。

用 `call` 代替会导致：**每次 observe 都多余地消耗一次模型调用**，而且会在 context 里多出一条 assistant 回复，污染对话结构。

---

### 10. `EventType` 有几个值？分别是什么？

**6 个**（我反编译确认）：

```java
REASONING      模型思考过程（含文本增量）
TOOL_RESULT    工具执行结果
HINT           系统提示
AGENT_RESULT   agent 最终结果
SUMMARY        压缩摘要
ALL            全订阅
```

**⚠️ 但要分清是哪一套**：这 6 个是**粗粒度** `stream()` 用的 `EventType`。

**细粒度**那套是 `streamEvents()` + `AgentEventType`，有 **31 种**：

```
AGENT_START / AGENT_END / AGENT_RESULT
MODEL_CALL_START / MODEL_CALL_END
TEXT_BLOCK_START / TEXT_BLOCK_DELTA / TEXT_BLOCK_END      ← 打字机用 DELTA
THINKING_BLOCK_START / DELTA / END
DATA_BLOCK_START / DELTA / END
TOOL_CALL_START / DELTA / END
TOOL_RESULT_START / TEXT_DELTA / DATA_DELTA / END
EXCEED_MAX_ITERS / REQUEST_STOP / HINT_BLOCK / ALL_TOOLS_DENIED / CUSTOM
REQUIRE_USER_CONFIRM / REQUIRE_EXTERNAL_EXECUTION / USER_CONFIRM_RESULT / EXTERNAL_EXECUTION_RESULT
SUBAGENT_EXPOSED
```

> **这里我 D2 第一版写错了**，说「`TEXT_BLOCK_DELTA` 在 2.0.5 里不存在」「32 种是错的」。
> 实际上指南说的是**细粒度**那套，**基本正确**（31 种）。我只查了接口上的 `stream()` 就下结论。
>
> **教训：「我在 A 处没找到」不等于「不存在」。接口上没有，具体类可能加。**

---

## JDK 21

### 11. `var list = Collections.emptyList()` 推成什么类型？为什么危险？

推成 **`List<Object>`**。

**危险有双重，我实测过：**

**第一重：编译期不拦你**

```java
var a = Collections.emptyList();
a.add("字符串");   // ✅ 编译通过
a.add(42);        // ✅ 编译通过  ← 这就是 List<Object> 的证据
```

如果写成 `List<String> a = Collections.emptyList();`，`a.add(42)` 会**编译错误**。

**第二重：运行时反而炸**

```java
Exception in thread "main" java.lang.UnsupportedOperationException
    at java.base/java.util.AbstractList.add(AbstractList.java:153)
```

因为 `Collections.emptyList()` 返回的是**不可变空列表**。所以你既丢掉了类型检查，又得到了一个根本不能写的列表。

**正确写法**：

```java
List<String> a = Collections.emptyList();       // 显式声明类型
var b = new ArrayList<String>();                // 要可变就明确写 new
```

---

### 12. `var count = 0` 是什么类型？

**`int`**。

**`var` 不会帮你「升级」类型**，它只是照抄右边的类型。

**怎么证明它是 int 而不是 long？** 用重载决议最直观（比反射更准，因为反射看到的是装箱后的 `Integer`）：

```java
static void f(int x)  { System.out.println("int 版本"); }
static void f(long x) { System.out.println("long 版本"); }

f(0);        // → int 版本
f(0L);       // → long 版本

var v = 0;
f(v);        // → int 版本   ← 证明 v 的静态类型是 int
```

我实测输出：

```
命中 int 版本
命中 long 版本
命中 int 版本     ← var v = 0 命中 int 重载
big2 type = Long  ← var big2 = 3000000000L 才是 Long
price type = Double
```

**四个相关坑：**

```java
var count = 0;              // int
var big = 3000000000;       // ❌ 编译错：整数太大（超 int 范围）
var big2 = 3000000000L;     // ✅ long
var price = 9.9;            // double（不是 float，也不是 BigDecimal）
var money = new BigDecimal("9.9");  // ✅ 金额一定用 BigDecimal
```

`0L` → `Long`，`0` → `Integer`。**要 long 就写 `L`。**

---

### 13. 判断"该不该用 var"的标准是哪一句？

> **右边写完之后，读代码的人能不能一眼看出类型？能 → 用；不能 → 别用。**

完整一句话：

> **`var` 是给「读代码的人」省事的，不是给「写代码的人」省事的。**

**✅ 该用**（右边类型自明）：

```java
var ctx = RuntimeContext.builder().userId("alice").build();   // 类型在名字里
var msgs = List.of(new UserMessage("hi"));                     // new/工厂够明确
var path = Path.of("/tmp/x");
```

**❌ 不该用**（四类）：

| 场景 | 例子 | 后果 |
| --- | --- | --- |
| 泛型工厂 | `var x = Collections.emptyList()` | 推成 `List<Object>` |
| 数字字面量 | `var n = 0` | 是 `int` 不是 `long` |
| 返回值类型不明显 | `var r = service.query(p)` | 读的人得跳进去看 |
| 需要类型参与重载决议 | `var s = null` | 直接编译错误 |

---

## 13 题里最值钱的三个

| # | 结论 | 为什么值钱 |
| --- | --- | --- |
| 5 | **不是 AI 记住了，是历史被重发** | 想通这条，后面压缩/记忆/成本全都通了 |
| 6 | 槽位是**三元组**，多一层 userId | 多租户隔离的物理基础 |
| 11 | `var` + `emptyList()` 双重陷阱 | 编译不拦 + 运行不能写 |

---

# 第十一部分：复盘

打开 `notes/day02-复盘.md`，填完：

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
git add -A
git commit -m "day02: RuntimeContext vs AgentState 完成"
```

---

# 附：卡住自查

| 症状 | 原因 | 解决 |
| --- | --- | --- |
| 想找 `streamEvents` 找不到 | 它在 `ReActAgent` / `HarnessAgent` **具体类**上，不在 `StreamableAgent` 接口上 | 用具体类引用，别用接口类型 |
| 找不到 `TEXT_BLOCK_DELTA` | 它是 `AgentEventType`（细粒度 31 种）的，不是 `EventType`（6 种）的 | 用 `streamEvents()` 而不是 `stream()` |
| `eventTypes(Set)` 编译错 | 它是 varargs | `.eventTypes(a, b)` |
| `Failed to create model` | `.model(String)` 会立刻解析 | 断言代码别调 `.model()` |
| 换 sessionId 后不记得 | **这是正确行为** | 槽位变了就是新记忆 |

---

> **明天 D3**：事件流深入 + 写流式 REPL
> 今天知道有 6 个 EventType，明天要拿它做真的打字机效果，并用 `Ctrl+C` 走 `AgentRun.cancel()`。
> JDK 21 侧：**switch 模式匹配**，正好用来分发这 6 种事件。
