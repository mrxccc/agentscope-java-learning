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

# 第九部分之二：自测答案（先自己答，答完再对）

> ⚠️ 别先看答案。先口头答一遍，再对照。**答错的地方才是你真正的收获。**

## 1. `streamEvents()` 和 `stream()` 的返回类型分别是什么？

| 方法 | 返回类型 |
| --- | --- |
| `streamEvents(...)` | **`Flux<AgentEvent>`** |
| `stream(msgs, opts)` | **`Flux<Event>`** |

**两个都是 `Flux`（多个元素），不是 `Mono`。**

差别在**元素类型**：

```java
// 细粒度
Flux<io.agentscope.core.event.AgentEvent> events = agent.streamEvents(msg, ctx);

// 粗粒度
Flux<io.agentscope.core.agent.Event> events = agent.stream(msgs, opts);
```

**这两个类没有继承关系**，是完全独立的两套体系：

```
io.agentscope.core.event.AgentEvent      ← 抽象基类，31 个子类
io.agentscope.core.agent.Event           ← 独立类，只有 type/message/isLast/source
```

> 混淆点：名字都叫 Event，但一个在 `core.event` 包，一个在 `core.agent` 包。看包名才能分清。

---

## 2. 为什么在 `StreamableAgent` 接口上找不到 `streamEvents()`？

**因为 `streamEvents()` 声明在具体类上，不在接口上。**

我反编译确认的实际情况：

```
io.agentscope.core.agent.StreamableAgent  (接口)
  └── 只有 stream(msgs, StreamOptions) → Flux<Event>

io.agentscope.core.ReActAgent  (实现类)
  └── 多了 streamEvents(msg, ctx) → Flux<AgentEvent>
  └── 多了 prepareRun(...) / prepareCall(...)

io.agentscope.harness.agent.HarnessAgent  (实现类)
  └── 同样有 streamEvents(...)
```

**为什么这样设计**：`StreamableAgent` 是最小契约（粗粒度流），`streamEvents` 是具体实现提供的**增强能力**。

**实践影响**：

```java
Agent agent = ...;                          // 接口类型
agent.streamEvents(...);                    // ❌ 编译不过，接口没这个方法
```

```java
HarnessAgent agent = HarnessAgent.builder()...build();   // 具体类型
agent.streamEvents(...);                                  // ✅ 可以
```

> **这是我的真实错误**：D2 我只查了接口就下结论「指南错了」。
> **排查 API 的正确顺序：先具体类，再接口。** 接口上的方法永远不多于具体类。

---

## 3. `AgentEventType` 有几个值？`EventType` 有几个？

**`AgentEventType` = 31 个，`EventType` = 6 个。**

我已经跑代码确认过：

```
[粗粒度] io.agentscope.core.agent.EventType
  数量: 6     → REASONING / TOOL_RESULT / HINT / AGENT_RESULT / SUMMARY / ALL

[细粒度] io.agentscope.core.event.AgentEventType
  数量: 31    → AGENT_START / AGENT_END / AGENT_RESULT / MODEL_CALL_START / ...
```

**31 个按用途分十组：**

| 组 | 数量 | 成员 |
| --- | :-: | --- |
| 生命周期 | 3 | AGENT_START / AGENT_END / AGENT_RESULT |
| 模型调用 | 2 | MODEL_CALL_START / MODEL_CALL_END |
| 文本块 | 3 | TEXT_BLOCK_START / DELTA / END |
| 思考块 | 3 | THINKING_BLOCK_START / DELTA / END |
| 数据块 | 3 | DATA_BLOCK_START / DELTA / END |
| 工具调用 | 3 | TOOL_CALL_START / DELTA / END |
| 工具结果 | 4 | TOOL_RESULT_START / TEXT_DELTA / DATA_DELTA / END |
| 控制 | 5 | EXCEED_MAX_ITERS / REQUEST_STOP / HINT_BLOCK / ALL_TOOLS_DENIED / CUSTOM |
| HITL | 4 | REQUIRE_USER_CONFIRM / REQUIRE_EXTERNAL_EXECUTION / USER_CONFIRM_RESULT / EXTERNAL_EXECUTION_RESULT |
| 子 agent | 1 | SUBAGENT_EXPOSED |

> 记忆法：**1（子agent）+ 2（模型调用）+ 3×5（五个「三件套」）+ 4×2（工具结果 + HITL）+ 5（控制）= 31**

**为什么指南说「32 种」**：数字对得上，可能是把某个内部/保留类型也算进去了。**31 是实测数字**。

---

## 4. 打字机效果用哪个事件？为什么用 `print` 不用 `println`？

**用 `TEXT_BLOCK_DELTA`，配合 `System.out.print()`。**

```java
case TextBlockDeltaEvent t -> System.out.print(t.getDelta());
//                                            ^^^^^ print，不是 println
```

**原因**：一个回答被切成几十个片段，每个片段只是一小段文字（甚至一个字符）：

实际实测数据：

```
TEXT_BLOCK_DELTA 出现 47 次
增量片段:
  [1] "Re"
  [2] "Act"
  [3] " "
  [4] "是一种"
  [5] "让"
```

用 `print` 时，这些片段首尾相接：

```
ReAct 是一种 让...
→ ReAct 是一种让...
```

用 `println` 时，每个片段各占一行：

```
Re
Act

是一种
让
→ 完全乱套
```

**必须做的实验**：把代码里的 `print` 改成 `println` 跑一次，你会看到输出被拆成几十行。改回来。

> 相关坑：**别用管道重定向看效果**。`mvn ... | Select-Object` 会缓冲输出，看起来像一次性输出。必须在真实终端里看。

---

## 5. 为什么 `AgentEvent` 的 switch 必须写 `default`？

**因为 `AgentEvent` 是普通的 `abstract class`，不是 `sealed`。**

我反编译确认：

```java
public abstract class io.agentscope.core.event.AgentEvent {
//     ^^^^^^^^     ^^^^^^^^
//     abstract    没有 sealed 修饰
```

**它有 31 个直接子类**（`core/event/` 包下有 32 个 `*Event.class`，其中 `AgentEvent.class` 是基类自己）。

> 这 31 个子类正好对应 31 个 `AgentEventType` —— **一个类型一个类，一一对应**。

**为什么这不 sealed 就必须写 default**：

| 类型 | switch 穷尽性 |
| --- | --- |
| `sealed interface` / `sealed class` | 编译器知道所有子类型，**漏一个就编译错误** |
| 普通 `abstract class` | 编译器不知道未来会不会加子类，**必须有 default** |

```java
switch (e) {
    case TextBlockDeltaEvent t -> ...
    case ToolCallStartEvent t  -> ...
    default -> {}       // ← 必须有，否则编译错误
}
```

**如果哪天 AgentScope 把 `AgentEvent` 改成 `sealed`**，那时候：

```java
// 编译器会在你漏写某个事件类型时报错
// 这对框架升级特别有价值：新增事件时，你的 switch 会提醒你去处理
```

> 这就是 sealed 的最大价值：**把运行时的「漏处理」提前到编译期**。
>
> ⚠️ 补充一句准确的话：我查了 2.0.5 的实际代码，`PermissionDecision` 是 `public final class`（配 `PermissionBehavior` 枚举），**不是 sealed**。所以框架自己也没怎么用 sealed。你要用 sealed 的话，那是**你写业务代码时**的工具（比如自己的工具执行结果类型）。

---

## 6. `when` 守卫的作用是什么？举一个例子。

**`when` 是模式匹配的附加条件**：只有类型匹配**且**条件成立，才走这一支。

```java
switch (e) {
    case ToolCallStartEvent t when "delete_file".equals(t.getToolCallName()) ->
            System.out.print("[危险操作，需要审批]");

    case ToolCallStartEvent t ->
            System.out.print("[工具] " + t.getToolCallName());

    default -> {}
}
```

**要点**：

1. **顺序从特殊到一般**。带 `when` 的必须放在同类型不带 `when` 的前面，否则永远匹配不到。
2. `when` 里可以访问模式变量 `t`（因为类型已经确定）。
3. 编译期会检查 `when` 的表达式能否求值（不能有未初始化变量）。

**实际用途**（D6 会真的用到）：

```java
// 按工具名分流：只读工具直接放行，写操作走审批
switch (event) {
    case ToolCallStartEvent t when READ_ONLY_TOOLS.contains(t.getToolCallName()) ->
            allow(t);
    case ToolCallStartEvent t ->
            requireApproval(t);
    default -> {}
}
```

**对比旧写法**：

```java
// JDK 17：嵌套 if，读起来是两层判断
if (e instanceof ToolCallStartEvent) {
    ToolCallStartEvent t = (ToolCallStartEvent) e;
    if ("delete_file".equals(t.getToolCallName())) {
        ...
    } else {
        ...
    }
}
```

> `when` 把「类型判断 + 值判断」合并到一行，而且顺序在语法层面就表达了优先级。

---

## 7. `blockLast()` 和 `block()` 的区别？

| | `block()` | `blockLast()` |
| --- | --- | --- |
| 适用类型 | **`Mono<T>`** | **`Flux<T>`** |
| 行为 | 等那**一个**值 | 等**最后一个**元素（流结束） |
| 用错会怎样 | 对 Flux 用 compile 就报错 | 对 Mono 用也报错 |

```java
// Mono（单值）→ block()
Msg reply = agent.call(msg, ctx).block();

// Flux（多值）→ blockLast()
agent.streamEvents(msg, ctx)
     .doOnNext(e -> render(e))
     .blockLast();          // ← 等整条流跑完
```

**为什么 CLI 里可以阻塞**：`main` 线程本来就是阻塞的，整进程只跑一次。和 D1 讲的 `.block()` 道理一样 —— **进程边界阻塞是合理的**。

**WebFlux 里绝对不行**：那会卡住 event loop，D11 会踩。

**补一个容易混的**：

```java
// 如果你只想要 Flux 里所有元素（比如收集事件做统计）
List<AgentEvent> all = agent.streamEvents(msg, ctx).collectList().block();
//                                                          ^^^^^
// collectList() 把 Flux 变成 Mono<List>，所以这里用 block()
```

> 判断口诀：**Flux 直接消费 → `blockLast()`；Flux 转成 Mono 后 → `block()`。**

---

## 8. 一次 call 里模型可能被调用几次？为什么？

**至少 1 次，有工具调用时 = 「工具调用轮次 + 1」次。**

我用一个带工具的问题实测了：

```
问题："请用 memory_search 工具搜索一下 'ReAct'，然后告诉我搜到了什么。"

=== 事件统计 ===
  AGENT_START                  1
  MODEL_CALL_START             2      ← 模型被调用了 2 次
  TEXT_BLOCK_START             2
  TEXT_BLOCK_DELTA             180
  TOOL_CALL_START              1      ← 1 次工具调用
  TOOL_CALL_DELTA              8
  TOOL_CALL_END                1
  MODEL_CALL_END               2
  TOOL_RESULT_START            1
  TOOL_RESULT_TEXT_DELTA       1
  TOOL_RESULT_END              1
  AGENT_RESULT                 1
  AGENT_END                    1
```

**为什么是 2 次**：

```
第 1 次模型调用
  ↓ 模型说"我要调 memory_search，参数是 ReAct"
  ↓
执行工具，拿到结果
  ↓
第 2 次模型调用
  ↓ 这次带上工具结果："搜索结果如下……，现在回答用户"
  ↓
输出最终答案
```

**模型本身不能执行工具**，只能"请求调用"。所以每次工具调用都需要**再问一次模型**，把结果喂回去。

**公式**：

```
模型调用次数 = 工具调用轮次 + 1
```

**如果是两轮工具调用**（模型先查 A，发现不够又查 B）：

```
MODEL_CALL_START × 3
TOOL_CALL_START  × 2
```

**这就是 ReAct 循环的物理形态**：Reasoning → Acting → Observation → Reasoning → ...

**工程含义**：

1. **每个工具调用都多一次模型调用 → 多一次 token 成本和延迟**
2. `maxIters` 限制的是循环轮数，防止模型无限调工具
3. 这也解释了为什么 `EXCEED_MAX_ITERS` 是一个事件类型 —— 它是真实会发生的

---

## 8 题里最值钱的三个

| # | 结论 | 为什么值钱 |
| --- | --- | --- |
| 2 | **接口上找不到 ≠ 不存在** | 这是我真实犯的错，也是排查任何 API 的通用法则 |
| 5 | **不是 sealed 就必须写 default** | 理解 sealed 的价值（编译期穷尽检查） |
| 8 | **模型调用次数 = 工具轮次 + 1** | 直接影响成本估算和延迟预算 |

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
