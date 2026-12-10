# Day 3 · 细粒度事件流 + 流式 REPL + switch 模式匹配

> 日期：2026-12-10　预计 75 分钟
> 前置：D2（RuntimeContext vs AgentState）
> JDK 21 落点：**switch 类型模式匹配**（JEP 441）
> 目标：写一个真能用的命令行 REPL，打字机效果 + 工具调用可见

---

# 第一部分：30 秒看懂今天

今天只有两件事：

1. **`streamEvents()` 拿 31 种细粒度事件**（不是 D2 讲的 6 种粗粒度）
2. **用 switch 模式匹配分发事件**，不再强转

```
你输入一句话
  ↓
agent.streamEvents(msg, ctx)   ← Flux<AgentEvent>
  ↓
switch (event) {
    case TextBlockDeltaEvent t -> 直接打印 t.getDelta()   ← 打字机
    case ToolCallStartEvent t  -> 打印工具名
    ...
}
```

---

# 第二部分：先搞清两套事件系统

## 2.1 为什么会有两套

框架里有两个层次的观察需求：

| 你要什么 | 用哪套 |
| --- | --- |
| 只要「在思考 / 出结果」 | 粗粒度 `stream()`，6 种 |
| 打字机、工具参数过程、HITL 审批 | 细粒度 `streamEvents()`，31 种 |

## 2.2 对照表

| | 细粒度 | 粗粒度 |
| --- | --- | --- |
| 方法 | **`streamEvents(...)`** | **`stream(msgs, opts)`** |
| 返回 | `Flux<AgentEvent>` | `Flux<Event>` |
| 枚举 | `core.event.AgentEventType` | `core.agent.EventType` |
| 数量 | **31** | **6** |
| 声明在 | **`ReActAgent` / `HarnessAgent`（具体类）** | `StreamableAgent`（接口） |
| 参数 | 只要 `Msg` + `RuntimeContext` | 要 `StreamOptions` |

## 2.3 ⚠️ 一个排查教训（我今天刚踩）

D2 我判断「指南的 `streamEvents` 不存在」，因为我在 `StreamableAgent` 接口上只找到 `stream()`。

**错在**：`streamEvents()` 声明在**具体类** `ReActAgent` 和 `HarnessAgent` 上，不在接口上。

> **排查 API 的正确顺序**：
> 1. `javap -p 具体类` ← 先看这个，它可能有接口没有的方法
> 2. `javap -p 接口`
> 3. 都不行，才说"不存在"
>
> **「我在 A 处没找到」≠「不存在」。**

**自己验证一遍**：

```powershell
$h='D:\software\develop\maven\repo\io\agentscope\agentscope-harness\2.0.5\agentscope-harness-2.0.5.jar'
$core='D:\software\develop\maven\repo\io\agentscope\agentscope-core\2.0.5\agentscope-core-2.0.5.jar'

# 接口上有什么
& 'C:\Program Files\Java\jdk-21\bin\javap.exe' -classpath $core io.agentscope.core.agent.StreamableAgent

# 具体类上有什么（会发现 streamEvents）
& 'C:\Program Files\Java\jdk-21\bin\javap.exe' -classpath "$h;$core" io.agentscope.harness.agent.HarnessAgent | Select-String stream
```

---

# 第三部分：31 种 AgentEventType

## 3.1 按用途分组

**生命周期（3）**

```
AGENT_START / AGENT_END / AGENT_RESULT
```

**模型调用（2）**

```
MODEL_CALL_START / MODEL_CALL_END
```

**文本块（3）—— 打字机核心**

```
TEXT_BLOCK_START / TEXT_BLOCK_DELTA / TEXT_BLOCK_END
```

**思考块（3）—— reasoning 模型的思维链**

```
THINKING_BLOCK_START / THINKING_BLOCK_DELTA / THINKING_BLOCK_END
```

**结构化数据块（3）**

```
DATA_BLOCK_START / DATA_BLOCK_DELTA / DATA_BLOCK_END
```

**工具调用（3）**

```
TOOL_CALL_START / TOOL_CALL_DELTA / TOOL_CALL_END
```

**工具结果（4）**

```
TOOL_RESULT_START / TOOL_RESULT_TEXT_DELTA / TOOL_RESULT_DATA_DELTA / TOOL_RESULT_END
```

**控制类（5）**

```
EXCEED_MAX_ITERS / REQUEST_STOP / HINT_BLOCK / ALL_TOOLS_DENIED / CUSTOM
```

**人机协同 HITL（4）—— D6 重点**

```
REQUIRE_USER_CONFIRM / REQUIRE_EXTERNAL_EXECUTION
USER_CONFIRM_RESULT / EXTERNAL_EXECUTION_RESULT
```

**子 agent（1）—— D13**

```
SUBAGENT_EXPOSED
```

## 3.2 一次 call 的典型事件顺序

```
AGENT_START
  MODEL_CALL_START
    TEXT_BLOCK_START
      TEXT_BLOCK_DELTA   ← 反复多次，每次一小段
    TEXT_BLOCK_END
  MODEL_CALL_END
  TOOL_CALL_START        （如果模型要调工具）
    TOOL_CALL_DELTA
  TOOL_CALL_END
  TOOL_RESULT_START
    TOOL_RESULT_TEXT_DELTA
  TOOL_RESULT_END
  MODEL_CALL_START       ← 带着工具结果再问一次模型
    ...
  MODEL_CALL_END
AGENT_RESULT
AGENT_END
```

> 注意：**模型可能被调用多次**（每次工具调用后要再问一次）。这就是 ReAct 循环。

---

# 第四部分：JDK 21 switch 类型模式匹配

## 4.1 JDK 17 的写法

```java
// 先判 type，再强转 —— 两处要同步维护，改错一个就 ClassCastException
if (e.getType() == AgentEventType.TEXT_BLOCK_DELTA) {
    TextBlockDeltaEvent t = (TextBlockDeltaEvent) e;   // 强转
    System.out.print(t.getDelta());
}
```

**问题**：
- `type` 和实际类必须一一对应，靠人保证
- 每个分支都要写一次强转
- 想按类型加条件（比如"只在 delta 非空时"）得嵌套 if

## 4.2 JDK 21 的写法

```java
switch (e) {
    case TextBlockDeltaEvent t -> System.out.print(t.getDelta());
    case ToolCallStartEvent t  -> System.out.print("\n[工具] " + t.getToolCallName());
    case RequireUserConfirmEvent ev -> System.out.print("\n[需审批]");
    default -> {}
}
```

**直接按运行时类型分发**，不用 `getType()`，不用强转。

## 4.3 带守卫条件（when）

```java
switch (e) {
    case ToolCallStartEvent t when "dangerous_tool".equals(t.getToolCallName()) ->
            System.out.print("[危险工具，要拦截]");
    case ToolCallStartEvent t ->
            System.out.print("[工具] " + t.getToolCallName());
    default -> {}
}
```

`when` 是守卫，只有条件成立才匹配这一支。**注意顺序**：特殊在前面，通用在后面。

## 4.4 和 record 模式配合（D5 会用到）

```java
// 如果事件是 record，可以直接解构
record Point(int x, int y) {}

switch (obj) {
    case Point(int x, int y) when x > 0 -> System.out.println("第一象限 " + x + "," + y);
    case Point(int x, int y) -> System.out.println("其他 " + x + "," + y);
    default -> {}
}
```

AgentScope 的事件类不是 record（是普通 class + getter），所以这里只能用**类型模式**，不能用 record 模式解构。

## 4.5 编译期能帮你抓什么

```java
// 如果 e 的静态类型是 sealed interface，switch 可以不写 default（编译器检查穷尽性）
// 但 AgentEvent 不是 sealed，所以必须有 default
switch (e) {
    case TextBlockDeltaEvent t -> ...
    default -> {}   // ← 必须有
}
```

**这一点值得注意**：`AgentEvent` 是 `abstract class`，不是 `sealed`，所以新版本可能加新事件类型，**你必须写 `default`**。

> 如果哪天 AgentScope 把 `AgentEvent` 改成 `sealed`，那时 switch 就能做到「漏一个编译不过」。这是 sealed 的最大价值。

---

# 第五部分：今天的代码

```
code/day03-event-stream/
├── pom.xml
└── src/main/java/course/day03/
    ├── EventTypesDemo.java    ← 不需要 key，打印 31 种事件 + 生命周期图
    ├── StreamingRepl.java     ← 需要 key，真正的流式 REPL
    └── EventProbe.java        ← 需要 key，统计事件次数，验证「真的是流式」
```

## 5.1 先跑不需要 key 的

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
. .\tools\check-env.ps1
cd code\day03-event-stream
mvn -q compile exec:java "-Dexec.mainClass=course.day03.EventTypesDemo"
```

**应该看到 31 种事件全部列出**，末尾有生命周期图。

这个输出我实测过：

```
[粗粒度] io.agentscope.core.agent.EventType
  数量: 6
[细粒度] io.agentscope.core.event.AgentEventType
  数量: 31
    AGENT_START                  agent 开始
    ...
    TEXT_BLOCK_DELTA             文本增量 ★ 打字机效果
```

## 5.2 再跑需要 key 的 REPL

```powershell
mvn -q exec:java "-Dexec.mainClass=course.day03.StreamingRepl"
```

**交互命令**：

```
/events   开关事件详情（能看到所有事件类型名）
/exit     退出
```

**验收标准**：

1. 输入问题后，**文字是一个字一个字出来的**（不是等半天然后整段出现）
2. `/events` 打开后，能看到 `[MODEL_CALL_START]`、`[TEXT_BLOCK_START]` 这些
3. 问一个需要工具的问题，能看到 `[调用工具]`

> ⚠️ **注意**：如果把输出重定向到文件或用管道（`| Select-Object`），流式效果会被**缓冲**掉，看起来像一次输出。要看打字机效果，必须在**真实终端**里直接跑。

## 5.3 用探针验证「真的是流式」（重要）

REPL 里看不出效果没关系，我写了个 `EventProbe` 专门统计。**实测输出**：

```
=== 事件统计 ===
  AGENT_START                  1 次
  MODEL_CALL_START             1 次
  TEXT_BLOCK_START             1 次
  TEXT_BLOCK_DELTA             47 次      ← 关键
  TEXT_BLOCK_END               1 次
  MODEL_CALL_END               1 次
  AGENT_RESULT                 1 次
  AGENT_END                    1 次

=== TEXT_BLOCK_DELTA 分析 ===
  增量片段数: 47
  ✅ 确认是流式（多次增量），片段示例:
     [1] "Re"
     [2] "Act"
     [3] " "
     [4] "是一种"
     [5] "让"

  整条流耗时: 1211 ms（事件数 54）
```

**这张表就是今天的核心证据**：

- 一次回答被切成了 **47 个片段**
- 整条流耗时 **1211 ms**
- 每个片段到达时就能立刻渲染 → **这就是打字机效果的物理基础**

```powershell
mvn -q exec:java "-Dexec.mainClass=course.day03.EventProbe"
```

**自己跑一遍**，重点看 `TEXT_BLOCK_DELTA` 的**次数**。如果只有 1 次，说明模型/网络没分片（少见），但框架层面的事件流是正常的。

---

# 第六部分：核心代码解读

## 6.1 打字机的关键

```java
agent.streamEvents(new UserMessage(line), ctx)
        .doOnNext(e -> render(e, verbose))
        .blockLast();
```

- `streamEvents` → `Flux<AgentEvent>`，**细粒度**
- `doOnNext` → 每来一个事件就处理（不阻塞流）
- `blockLast` → 等流结束才返回（因为是 CLI，没有 UI 事件循环）

## 6.2 渲染逻辑

```java
switch (e) {
    // 文本增量：直接 print，不加换行 → 打字机效果
    case TextBlockDeltaEvent t -> System.out.print(t.getDelta());

    // 工具调用：换行 + 灰字
    case ToolCallStartEvent t -> System.out.print(dim("\n  [调用工具] " + t.getToolCallName()));

    // 其他：详细模式下才显示类型名
    default -> { if (verbose) System.out.print("[" + e.getType() + "]"); }
}
```

**注意 `System.out.print` 不是 `println`** —— 增量片段之间不能换行，否则就变成一行一个字了。

## 6.3 为什么 `blockLast()` 而不是 `block()`

`blockLast()` 等**最后一个元素**（也就是整个流结束），返回最后那个元素。
`block()` 等的是 `Mono` 的那一个值。

对 `Flux` 用 `blockLast()` 才是"跑完整条流"。

---

# 第七部分：一页纸总结

## 7.1 两套事件系统

```
细粒度  streamEvents()  →  Flux<AgentEvent>  →  AgentEventType（31）
        优点：什么都能拿到（打字机、工具过程、HITL）
        缺点：要自己写 switch 分发

粗粒度  stream(msgs, opts)  →  Flux<Event>  →  EventType（6）
        优点：简单，只要关心"思考/结果"
        缺点：拿不到细粒度过程
```

## 7.2 三条必记

1. **`streamEvents` 在具体类上，不在接口上** —— 排查 API 先看具体类
2. **打字机用 `TEXT_BLOCK_DELTA` + `System.out.print`**（不是 println）
3. **`AgentEvent` 不是 sealed，所以 switch 必须写 `default`**

## 7.3 switch 模式匹配的价值

| JDK 17 | JDK 21 |
| --- | --- |
| `if (type == X) { ((X) e).xxx() }` | `case X x -> x.xxx()` |
| type 和类要人工保持同步 | 编译器保证一致 |
| 加条件要嵌套 if | `when` 守卫 |

---

# 第八部分：动手验证

## 8.1 必须做的三件事

- [ ] 跑 `EventTypesDemo`，数出 31 种
- [ ] 跑 `StreamingRepl`，确认是**一个字一个字**出来的
- [ ] `/events` 打开，看到 `MODEL_CALL_START` / `TEXT_BLOCK_START` / `TEXT_BLOCK_DELTA`

## 8.2 改一处代码（重要）

把 `StreamingRepl` 里的

```java
case TextBlockDeltaEvent t -> System.out.print(t.getDelta());
```

改成

```java
case TextBlockDeltaEvent t -> System.out.println(t.getDelta());
```

**重跑，观察区别。**

你会看到每个增量都换行了 —— 这就是"print vs println"对打字机效果的影响。

改回来。

---

# 第九部分：自测

1. `streamEvents()` 和 `stream()` 的返回类型分别是什么？
2. 为什么在 `StreamableAgent` 接口上找不到 `streamEvents()`？
3. `AgentEventType` 有几个值？`EventType` 有几个？
4. 打字机效果用哪个事件？为什么用 `print` 不用 `println`？
5. 为什么 `AgentEvent` 的 switch 必须写 `default`？
6. `when` 守卫的作用是什么？举一个例子。
7. `blockLast()` 和 `block()` 的区别？
8. 一次 call 里模型可能被调用几次？为什么？

---

# 第十部分：复盘

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
git add -A
git commit -m "day03: 细粒度事件流 + 流式 REPL + switch 模式匹配"
```

---

# 附：卡住自查

| 症状 | 原因 | 解决 |
| --- | --- | --- |
| `streamEvents` 调不到 | 变量类型是接口 `Agent`/`StreamableAgent` | 用 `HarnessAgent` 或 `ReActAgent` 类型 |
| 文字一次性出现 | 用了 `getDelta` 但拼成了整段，或用了 `println` | 用 `print` |
| 看不到工具事件 | 模型没决定调工具 | 换个明确需要工具的问题 |
| `default` 不写编译错 | switch 表达式必须穷尽 | 加 `default -> {}` |
| 事件流卡住不结束 | 忘了 `blockLast()` 或者下游没订阅 | CLI 里加 `blockLast()` |

---

> **明天 D4**：注解式工具 `@Tool`
> 今天只是「看到工具被调用」，明天要**自己写工具**让模型调。
> JDK 21 侧：**虚拟线程跑阻塞工具** —— 工具里调 JDBC / HTTP 时为什么不用调线程池。
