# Day 2 · RuntimeContext vs AgentState，以及三个动词

> 日期：2026-12-08（课程第 2 天）　预计 90 分钟
> 对应指南：§2.1–2.3（但**指南有错，本文已按 2.0.5 实际 API 修正**）
> JDK 21 落点：`var` 类型推断 —— 重点是**什么时候不该用**
> 目标：**今晚结束时，你能讲清楚「为什么必须有这两个东西」，而不是背下它们的区别。**

---

## 0. 今天要拆穿的三处文档错误

我昨天和今天实际反编译、实际跑，发现指南有三处和 2.0.5 不符。**先看这个，能省你半小时**：

| 指南写的 | 2.0.5 实际 | 影响 |
| --- | --- | --- |
| `streamEvents(msgs, ctx)` → `Flux<AgentEvent>` | **`stream(msgs, options)`** → `Flux<Event>` | 照指南写编译不过 |
| 「32 种类型化事件」 | **`EventType` 只有 6 个**：REASONING / TOOL_RESULT / HINT / AGENT_RESULT / SUMMARY / ALL | 找不到 `TEXT_BLOCK_DELTA` 这类常量 |
| `listSessionIds(userId)` 列 session | 传 agentId，**返回的是 userId 列表** | 名字骗人 |

第三处尤其坑：方法名叫 `listSessionIds`，实际干的是 `listUserIds`。

> 学习原则：**文档写的是意图，反编译和跑一遍才是事实。** 这不是挑刺，是工程必备能力 —— 你以后接入任何新框架都会遇到。

---

## 1. 先回答「为什么必须有两个」

很多人第一反应：**为什么不能只有一个上下文容器？**

假设只有一个，你会立刻撞上两个矛盾：

**矛盾一：生命周期不一样**

- 「这次请求带了什么 traceId、哪个租户」→ 只活几毫秒，请求结束就该垃圾回收
- 「用户上一轮说了什么」→ 要活到下次请求，甚至跨进程重启

放进同一个容器，你就得给它配两套清理策略，必然出错。

**矛盾二：能不能被改不一样**

- 请求上下文是**你写的**，别人不该动
- 会话状态是**框架写的**（存对话、存压缩摘要、存权限规则），你不该动

放在一起，就会出现「用户改了人格文件把框架状态搞崩」这类事故 —— D1 你已经见过工作区和状态为什么要分开了，**同一个道理**。

**所以：**

```
RuntimeContext  = 请求作用域（几毫秒）  → 用完就丢，不落盘
AgentState      = 会话作用域（几天）    → 由 AgentStateStore 持久化
```

---

## 2. 那张表（背下来）

| | `RuntimeContext` | `AgentState` |
| --- | --- | --- |
| **生命周期** | 单次 `call` | 跨 call / 跨进程 |
| **谁创建** | 你（业务代码） | 框架（`AgentStateStore` 读出来） |
| **存什么** | `userId` / `sessionId` / 请求 id / 业务对象 / 特性开关 | 对话上下文、压缩摘要、`replyId`、迭代计数、权限规则、工具状态、Plan Mode 状态 |
| **落盘吗** | **不落盘** | 落盘（`agent_state.json`） |
| **能塞自定义对象吗** | ✅ `put(Class, obj)` | ❌ 字段是固定的 |
| **典型错误** | 用它存对话历史 | 用它传租户信息 |

一句话记住：

> **`RuntimeContext` 是请求作用域的 ThreadLocal 替代品，`AgentState` 是会话作用域的数据库。**

---

## 3. 实测：`AgentState` 到底有哪几个字段

我反编译了 `io.agentscope.core.state.AgentState`，2.0.5 的字段是这些（**全部**）：

```java
private final String sessionId;              // 槽位坐标
private final String userId;                 // 槽位坐标
private String summary;                      // 压缩后的摘要
private final List<Msg> context;             // 对话上下文（就是它能记住上一轮的原因）
private String replyId;                      // 当前回复 id（HITL 恢复用）
private int curIter;                         // ReAct 循环迭代到第几轮
private boolean shutdownInterrupted;         // 是否被优雅关闭打断
private PermissionContextState permissionContext;   // 权限规则
private final ToolContextState toolContext;         // 工具状态
private final TaskContextState tasksContext;        // 任务列表
private final PlanModeContextState planModeContext; // Plan Mode 状态
```

**注意这四点：**

1. **`context` 是 `List<Msg>`** —— agent 能记住上一轮，就是因为它。D1 那个「第二轮答出天宇」的实验，本质是 `context` 里还留着第一轮的 Msg。
2. **没有 `Map` 字段** —— 你塞不进自定义对象。想传租户信息？只能进 `RuntimeContext`。
3. **`userId` / `sessionId` 存在 state 里** —— 它们是**槽位坐标**，不只是索引。
4. **`shutdownInterrupted`** —— 优雅关闭时标记，下次恢复从这里接。D18 会讲。

---

## 4. 落盘长什么样（实测）

运行 `ContextVsState` 后，我实际摸到的结构：

```
%TEMP%/agentscope-day02-state/
└── note-taker/                    ← agentId
    └── alice/                     ← userId
        └── s-b.json               ← sessionId.json
```

**三级目录 = 三个坐标。** 所以完整槽位是 `(agentId, userId, sessionId)` 三元组，不是二元组。

### ⚠️ 这里有个 API 名字骗人的地方

```java
store.listSessionIds("agent-A")   // → ["alice"]      ← 返回 userId！
store.listSessionIds("alice")     // → []             ← 传 userId 拿不到
```

方法名叫 `listSessionIds`，实际返回的是**一级子目录名**，也就是 userId。我写断言时按名字理解，结果跑出 `❌`，反编译才看清。

> **教训**：方法名是别人起的，可能是错的。**验证靠跑，不靠猜。**

---

## 5. 三个动词（D1 用过第一个，今天补齐）

```java
// 动词 1：call —— 跑完整个循环，只要最终回复
Mono<Msg> reply = agent.call(List.of(new UserMessage("...")), ctx);

// 动词 2：stream —— 逐事件流出，有 UI 就该用它
Flux<Event> events = agent.stream(
        List.of(new UserMessage("...")),
        StreamOptions.builder()
                .eventTypes(EventType.REASONING, EventType.AGENT_RESULT)  // ⚠️ varargs，不是 Set
                .incremental(true)
                .build()
);

// 动词 3：observe —— 只写入上下文，不触发推理
Mono<Void> observed = agent.observe(new UserMessage("记住：..."));
```

### `EventType` 只有 6 个（实测）

```
REASONING      ← 模型思考（含文本增量）
TOOL_RESULT    ← 工具执行结果
HINT           ← 系统提示
AGENT_RESULT   ← agent 最终结果
SUMMARY        ← 压缩摘要
ALL            ← 全订阅
```

指南说「32 种类型化事件」「`TEXT_BLOCK_DELTA`」—— 在 2.0.5 里**不存在**。想做流式打字机效果，用 `REASONING` + `incremental(true)`，从 `Event.getMessage()` 里取增量文本。

### `observe` 为什么重要

它是**多 agent 协作的基础**：

- `call` = 我说一句，你回一句
- `observe` = 我把一句话放进你的记忆，但**不要你当场回答**

D13 讲子 agent 时，主 agent 就是靠 `observe` 把子 agent 的结果塞进自己上下文的。

---

## 6. 今天的代码（两个文件，都能跑）

```
code/day02-context-state/
├── pom.xml
└── src/main/java/course/day02/
    ├── ContextVsState.java    ← 18 项断言，不需要 key
    ├── ThreeVerbs.java        ← 需要 key，真调模型
    └── ProbeStore.java        ← 一次性探针，摸清 store 结构
```

### 跑（先跑不需要 key 的）

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
. .\tools\check-env.ps1
cd code\day02-context-state
mvn -q compile exec:java "-Dexec.mainClass=course.day02.ContextVsState"
```

**我实测的输出（18 通过 0 失败）：**

```
--- 实验 A：RuntimeContext 是「一次性」的 ---
  ✅ ctx 里能拿回刚 put 的对象
  ✅ 新 ctx 拿不到上次 put 的对象（不跨请求）
  ✅ RuntimeContext.empty() 的 attributes 为空
  ✅ 同类型 put 会覆盖，不是追加
  ✅ 带 name 的重载可存多个同类型

--- 实验 B：AgentState 是「持久」的 ---
  ✅ state 落盘后能读回
  ✅ summary 保住了
  ✅ curIter 保住了
  ✅ userId/sessionId 作为槽位坐标一起存
  ✅ 换 sessionId 查不到
  ✅ listSessionIds(agentId) 返回的是 userId 列表（方法名有误导）

--- 实验 C：槽位是 (userId, sessionId) 这一对 ---
  ✅ 同 userId 同 sessionId → 同一槽位
  ✅ 同 userId 不同 sessionId → 不同槽位
  ✅ 不同 userId 同 sessionId → 不同槽位

--- JDK 21 落点：var ---
  ✅ var 推出来的类型正确
  ✅ var 对 List 推成 List<UserMessage>
  ✅ var 对 Path 也有效
  ✅ var 对 builder 链有效

=== 结果：18 通过，0 失败 ===
```

### 配了 key 再跑三个动词

```powershell
mvn -q exec:java "-Dexec.mainClass=course.day02.ThreeVerbs"
```

会看到 `call` / `stream` / `observe` 三种行为的差别。

---

## 7. JDK 21 落点：`var` 的边界

`var` 不是「省略类型」，是「让编译器替你写类型」。所以判断标准只有一条：

> **右边写完之后，读代码的人能不能一眼看出类型？能 → 用；不能 → 别用。**

### ✅ 该用

```java
var ctx = RuntimeContext.builder().userId("alice").sessionId("s").build();  // 类型在名字里
var msgs = List.of(new UserMessage("hi"));                                   // new 写清楚了
var path = Path.of("/tmp/x");
var events = agent.stream(msgs, opts).collectList();                          // 链式够明确
```

### ❌ 不该用

```java
// ① 泛型工厂 —— 会推成 List<Object>，后面全崩
var list = Collections.emptyList();      // List<Object>，不是 List<String>
List<String> list = Collections.emptyList();  // 必须显式

// ② 数字字面量 —— var 不会帮你升级
var count = 0;                 // int，不是 long
var big = 3000000000;          // ❌ 直接编译错（超 int 范围），必须写 3000000000L

// ③ 方法返回值类型不明显
var result = someService.query(param);   // 读代码的人得跳进 query() 才知道类型

// ④ 链式中间变量，下一步依赖类型
var sb = new StringBuilder();  // 这个还好，但下面这种就危险：
var data = fetch();            // fetch() 返回什么？谁知道。
```

### 今天代码里踩到的一个细节

我原本在 `var` 那段写了：

```java
var agent = HarnessAgent.builder()
        .name("t")
        .model("deepseek:deepseek-chat")   // ← 这里就会去解析 provider
        .build();
```

**没有 key 直接抛异常**：`Failed to create model for id: deepseek:deepseek-chat`。

因为 `.model(String)` **不是纯粹的 setter** —— 它立刻调 `ModelRegistry.resolve()` 创建模型对象。

> **教训**：**builder 链不等于「只组装」**。有些 setter 有副作用（会立刻创建对象、连数据库、读文件）。
> 这也是为什么断言类代码应该尽量不碰外部依赖 —— 我今天被迫把它改成不 `.build()`。

---

## 8. 今晚自测（口头答）

**概念（必答）**

1. 为什么不能只有一个上下文容器？说出两个矛盾。
2. `RuntimeContext` 里放什么？`AgentState` 里放什么？各举一个放错会出事的例子。
3. `AgentState` 里哪个字段让 agent 能记住上一轮？
4. 完整槽位是几个坐标？分别是什么？
5. 我把租户信息放进 `RuntimeContext.put`，为什么不能放 `AgentState`？
6. 用户 A 和用户 B 用同一个 agent 实例，为什么不会串台？

**三个动词**

7. `call` 和 `stream` 的区别？有 UI 该用哪个？
8. `observe` 和 `call` 的区别？它为什么不能被 `call` 替代？
9. `EventType` 有几个值？如果指南告诉你「32 种」，你信谁？

**JDK 21**

10. `var list = Collections.emptyList()` 推出来是什么类型？为什么危险？
11. `var count = 0` 是什么类型？想让它变 `long` 该怎么写？
12. 判断「这里该不该用 var」的标准是哪一句？

---

## 9. 复盘模板

打开 `notes/day02-复盘.md`，然后：

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
git add -A
git commit -m "day02: RuntimeContext vs AgentState + 三个动词 + var 边界"
```

---

## 10. 卡住自查

| 症状 | 原因 | 解决 |
| --- | --- | --- |
| `找不到 streamEvents` | 指南写的是 1.x API | 2.0.5 用 `stream(...)` |
| `找不到 TEXT_BLOCK_DELTA` | 指南说 32 种事件，实际 6 个 | 用 `EventType.REASONING` + `incremental(true)` |
| `eventTypes(Set)` 编译错 | 它是 varargs 不是 Set | `.eventTypes(a, b)` 直接传 |
| `listSessionIds` 返回空 | 传错参数了，要传 agentId | 且返回的是 userId 列表 |
| `Failed to create model` | `.model(String)` 会立刻解析 | 断言代码别调 `.model()` |
| 换 sessionId 后不记得 | 这是**正确**行为 | 槽位变了就是新记忆 |

---

> **明天 D3 预告**：事件流深入 + 写一个流式 REPL。
> 今天只是「知道有 6 个 EventType」，明天要能**拿它做一个真的打字机效果**，并且 `Ctrl+C` 走 `AgentRun.cancel()` 而不是杀进程。
> JDK 21 侧：**switch 模式匹配**（JEP 441）—— 正好用来分发这 6 种事件。
