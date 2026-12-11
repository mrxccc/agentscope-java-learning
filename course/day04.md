# Day 4 · 注解式工具 @Tool + 虚拟线程跑阻塞工具

> 日期：2026-12-11　预计 75 分钟
> JDK 21 落点：**虚拟线程**（工具里阻塞不再需要调线程池）
> 目标：写出 3 个工具让模型真的调用

---

# 第一部分：30 秒看懂今天

```
你写一个普通 Java 方法，加 @Tool 注解
  ↓
toolkit.registerTool(你的对象)
  ↓
模型看到工具的 schema（名字+描述+参数）
  ↓
模型决定调用 → 框架执行你的方法 → 结果喂回模型
```

**你不需要写任何「工具协议」代码**。框架用反射生成 JSON Schema。

---

# 第二部分：@Tool 的三个必填/关键属性

## 2.1 完整注解签名（反编译确认）

```java
public @interface Tool {
    String name();                    // 工具名，模型看到的就是这个
    String description();             // 描述，模型靠它决定用不用
    boolean strict() default false;
    boolean readOnly() default false;         // 只读？
    boolean concurrencySafe() default false;  // 可并发？
    boolean timeoutManaged() default true;
    boolean externalTool() default false;     // HITL 用（D6）
    boolean stateInjected() default false;
    boolean returnDirect() default false;
    String[] dangerousFiles() default {};
    String[] dangerousDirectories() default {};
    Class<? extends ToolResultConverter> converter() default ...;
}
```

**实际会用到的主要是前四个**：`name` / `description` / `readOnly` / `concurrencySafe`。

## 2.2 `readOnly` 和 `concurrencySafe` 到底影响什么

| 属性 | 设 true 的含义 | 框架用它干什么 |
| --- | --- | --- |
| `readOnly` | 没有副作用 | 权限系统可自动放行；D6 会用到 |
| `concurrencySafe` | 多个调用互不影响 | 允许并行执行；false 则串行 |

**判断口诀**：

```
readOnly       = 这个工具会不会改世界？
concurrencySafe = 两个调用同时跑会不会打架？
```

**注意**：`readOnly=true` 不代表 `concurrencySafe=true`。一个只读但内部用共享可变缓存的工具，仍然不安全。

## 2.3 `@ToolParam`

```java
public String getOrder(
        @ToolParam(name = "orderId", description = "订单号，形如 SO-2024-001")
        String orderId)
```

三个字段：`name`、`description`、`required`（默认 true）。

**`description` 极其重要** —— 模型完全靠它决定传什么值。写「订单号」不如写「订单号，形如 SO-2024-001」。

---

# 第三部分：返回值怎么处理

## 3.1 三种返回方式

```java
// 1. 直接返回 String —— 最简单，框架自动包成成功结果
public String getOrder(String id) { return "状态: 已发货"; }

// 2. 返回 void —— 会变成 "(completed with no output)"
public void doSomething() { ... }

// 3. 返回 ToolResultBlock —— 可以明确标记失败
public ToolResultBlock cancel(String id) {
    if (bad) return ToolResultBlock.error("订单不存在");
    return ToolResultBlock.text("已取消");
}
```

## 3.2 ⚠️ 最容易被忽略的点：怎么让模型知道「失败了」

我实测过：如果工具出错时**返回一个普通字符串**：

```java
return "找不到订单: " + orderId;
```

模型看到的是「工具成功执行了，输出是这句话」。它不一定理解这是失败。

**明确标记失败**：

```java
return ToolResultBlock.error("订单不存在: " + orderId);
```

**对比**：

| 写法 | 模型看到 | 模型行为 |
| --- | --- | --- |
| `return "找不到订单"` | 成功，文本是"找不到订单" | 可能继续编造 |
| `ToolResultBlock.error("订单不存在")` | **失败**，原因是"订单不存在" | 更可能换个方式重试或告知用户 |

> 这条在 D6 讲「被拒绝的工具调用」时会再出现：**被拒的调用会变成模型可见的错误结果**，所以模型能自己改路子。

---

# 第四部分：今天的代码

```
code/day04-tools/
├── pom.xml
└── src/main/java/course/day04/
    ├── DemoTools.java         ← 三个工具（只读 / 写 / 阻塞）
    ├── ToolAgent.java         ← 注册工具 + 三轮对话
    └── VirtualThreadBench.java ← JDK 21 落点：阻塞任务线程成本对比
```

## 4.1 三个工具的设计

| 工具 | readOnly | concurrencySafe | 为什么这样设 |
| --- | :-: | :-: | --- |
| `get_order` | true | true | 纯查询，无副作用 |
| `cancel_order` | **false** | **false** | 改状态，且可能冲突 |
| `now_time` | true | true | 只读，内部 sleep 模拟阻塞 |

## 4.2 先跑 dry-run（不需要 key）

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
. .\tools\check-env.ps1
cd code\day04-tools
mvn -q compile exec:java "-Dexec.mainClass=course.day04.ToolAgent" "-Dexec.args=--dry-run"
```

预期：

```
[注册] 已注册 DemoTools 中的 3 个工具
[dry-run] 不调模型。工具注册成功即通过。
```

## 4.3 再跑真模型

```powershell
mvn -q exec:java "-Dexec.mainClass=course.day04.ToolAgent"
```

**我的实测输出**：

```
[第 1 轮] 你> SO-2024-001 这个订单什么状态？
AI>
  ⟨调用工具: get_order⟩
  SO-2024-001：状态**已发货**，用户 alice，金额 199 元。

[第 2 轮] 你> 帮我把 SO-2024-002 取消掉。
AI>
  ⟨调用工具: cancel_order⟩
  SO-2024-002 已取消（原状态：待付款）。

[第 3 轮] 你> 现在几点了？
AI>
  ⟨调用工具: now_time⟩

[最终数据状态]
  Order[id=SO-2024-002, user=bob, status=已取消, amount=88]   ← 状态真的变了
```

**三轮都正确调用了工具**，而且订单状态真的被改了。

> 顺便印证 D3 第 8 题：每轮都是一次工具调用，所以每轮都是 **2 次模型调用**。

---

# 第五部分：JDK 21 落点 —— 虚拟线程

## 5.1 问题是什么

工具里调 JDBC / HTTP / 文件 IO 都是**阻塞**的。

```
平台线程：1 个阻塞调用 = 1 个 OS 线程被占住
1000 个并发工具调用 = 1000 个 OS 线程 = 约 1GB 栈空间
```

## 5.2 虚拟线程的解法

```java
try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
    for (var task : tasks) {
        executor.submit(() -> blockingTool(task));
    }
}
```

**阻塞时自动让出 carrier 线程**，几百个虚拟线程可能只用几个 OS 线程。

## 5.3 实测对比

跑：

```powershell
mvn -q exec:java "-Dexec.mainClass=course.day04.VirtualThreadBench"
```

代码里是 500 个任务，每个阻塞 100ms。

**我的实测输出**：

```
任务数: 500, 每个阻塞: 100ms
--- 方式 A: 平台线程池（固定 200 个） ---
  完成 500/500 个，耗时 340 ms
--- 方式 B: 虚拟线程（每任务一个） ---
  完成 500/500 个，耗时 132 ms
```

**这里我要纠正一个常见说法。** 我原以为「两者耗时接近，虚拟线程只是省内存」，但实测虚拟线程**快了 2.5 倍**。

**为什么** —— 不是虚拟线程更快，是那 200 个平台线程**不够用**：

```
500 个任务 / 200 个线程 = 3 轮
每轮 100ms → 至少 300ms
实测 340ms ✓

虚拟线程：500 个并发，全部同时等 100ms
→ 约 100ms + 调度开销 = 132ms ✓
```

**所以准确的说法是**：

| 说法 | 对不对 |
| --- | --- |
| 「虚拟线程让单个任务变快」 | ❌ 错，单个任务耗时不变 |
| 「虚拟线程让阻塞任务的总耗时变短」 | ✅ 对，因为它能真并发 |
| 「虚拟线程主要是省内存」 | ⚠️ 一半对，省内存是副产品，**能真并发才是主因** |

**关键区别**：平台线程池的并发上限 = 池大小。虚拟线程的并发上限 ≈ 你愿意创建多少个。

> 这就是为什么它叫「虚拟」线程 —— **数量不再是稀缺资源**。

## 5.4 三个必须知道的点

**1. 不要池化虚拟线程**

```java
// ❌ 反模式
Executors.newFixedThreadPool(1000);  // 别用这个包虚拟线程

// ✅ 每任务一个
Executors.newVirtualThreadPerTaskExecutor();
```

虚拟线程创建成本极低，池化反而增加复杂度。

**2. `synchronized` 会钉住 carrier（JDK 21 限制）**

虚拟线程在 `synchronized` 块里阻塞时，carrier 被占住，虚拟线程的优势消失。

**JDK 24 才修**（JEP 491）。21 上优先用 `ReentrantLock`。

排查命令：`-Djdk.tracePinnedThreads=full`

**3. 虚拟线程是守护线程**

```java
Thread.ofVirtual().start(...);   // 主线程退出就没了
```

在 `main` 里要 `join()`，或者用 `try-with-resources` 包 executor。

## 5.5 和 AgentScope 的关系

**AgentScope 内部用的是响应式（Reactor），不是虚拟线程。**

那为什么还要学？因为**你写的工具是阻塞的**：

```java
@Tool(name = "query_db")
public String queryDb(String sql) {
    return jdbcTemplate.queryForObject(sql, String.class);   // ← 阻塞
}
```

这个阻塞调用发生在 Reactor 的 `boundedElastic` 线程池上。你要么调池参数，要么把工具改成异步。**理解虚拟线程模型，帮你知道「阻塞发生在哪里、代价多大」。**

---

# 第六部分：一页纸总结

## 6.1 写一个工具的三步

```java
// 1. 写方法 + 注解
@Tool(name = "get_order", description = "...", readOnly = true, concurrencySafe = true)
public String getOrder(@ToolParam(name = "orderId", description = "...") String orderId) { ... }

// 2. 注册
Toolkit toolkit = new Toolkit();
toolkit.registerTool(new DemoTools());

// 3. 挂到 agent
HarnessAgent.builder().toolkit(toolkit).build();
```

## 6.2 三条必记

| # | 结论 |
| --- | --- |
| 1 | `readOnly` 管权限，`concurrencySafe` 管并发，**两个维度不要混** |
| 2 | 失败要用 `ToolResultBlock.error()`，**别只返回一句话** |
| 3 | 虚拟线程抬高**并发上限**；21 上避开 `synchronized` |

---

# 第七部分：动手验证

- [ ] dry-run 通过，3 个工具注册成功
- [ ] 真跑：三轮对话模型都正确调用了工具
- [ ] 看 `[最终数据状态]`，`SO-2024-002` 变成「已取消」
- [ ] 跑 `VirtualThreadBench`，看两种方式的对比

## 改一处代码（重要）

把 `DemoTools.getOrder` 里的

```java
return "找不到订单: " + orderId;
```

改成

```java
return ToolResultBlock.error("订单不存在: " + orderId);
```

然后问模型一个**不存在的订单号**，观察模型反应的区别。

---

# 第八部分：自测

1. `readOnly` 和 `concurrencySafe` 分别影响什么？能举一个「只读但不并发安全」的例子吗？
2. 工具失败时，返回字符串和返回 `ToolResultBlock.error()` 有什么区别？
3. 虚拟线程让单个任务变快了吗？500 个阻塞任务为什么用虚拟线程总耗时更短？
4. 为什么不要用 `newFixedThreadPool` 池化虚拟线程？
5. JDK 21 里虚拟线程 + `synchronized` 会怎样？怎么避开？
6. AgentScope 内部用响应式，那学虚拟线程有什么用？
7. `@ToolParam` 的 `description` 为什么重要？
8. 一个工具返回 `void` 时，模型看到什么？

---

# 第九部分：复盘

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
git add -A
git commit -m "day04: @Tool 注解工具 + 虚拟线程"
```

---

# 附：卡住自查

| 症状 | 原因 | 解决 |
| --- | --- | --- |
| 模型不调工具 | description 写得太含糊 | 写清「什么时候用」+ 参数示例 |
| `IllegalStateException: duplicate tool` | 工具重名 | 默认 fail-fast，改名或用 `replaceAgentTool` |
| 工具没被注册 | 方法不是 public | `@Tool` 只扫 public 方法 |
| 模型传错参数类型 | 参数类型模型猜错 | `description` 里写清格式 |
| 工具执行超时 | 阻塞太久 | 检查是否该用虚拟线程/异步 |

---

> **明天 D5**：参数注入（Spring Bean 直接注入 tool）+ `ToolBase` 手写工具
> 今天工具的参数只能来自模型，明天要讲**怎么把登录用户/租户安全地传给工具，而模型看不见**。
> JDK 21 侧：**record 模式解构**。
