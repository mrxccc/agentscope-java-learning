# Day 8 · Middleware 五个切入位置

> 日期：2026-12-15　预计 75 分钟
> JDK 21 落点：函数式接口 + `@FunctionalInterface`
> 目标：写一个中间件，能记录每次模型调用并动态改 system prompt

---

# 一、30 秒看懂

## Middleware 是什么

**在框架的执行链上插一脚**，做日志、限流、改参数、兜底。

和你熟悉的这些东西是同一类：

```
Servlet Filter → Spring HandlerInterceptor → Reactor 的 doOnNext → AgentScope Middleware
```

## 五个插入点

```java
public interface MiddlewareBase {
    default int order();                                     // 执行顺序

    default Flux<AgentEvent> onAgent(...)         // 整个 call 前后
    default Flux<AgentEvent> onReasoning(...)     // 模型推理前后
    default Flux<AgentEvent> onActing(...)        // 工具执行前后
    default Flux<AgentEvent> onModelCall(...)     // 真正请求模型前后
    default Mono<String>     onSystemPrompt(...)  // 改 system prompt
}
```

**全是 `default` 方法** —— 你只覆写需要的那个，其余不用管。

---

# 二、⚠️ 先纠正一个常见误解

D1 我说过「扁平 Hook 体系 → 改成 Middleware」。这话对，但容易让人以为 Middleware 只是改名。

**真正的区别**：

| | 旧 Hook（1.x） | Middleware（2.x） |
| --- | --- | --- |
| 形态 | 事件回调（`onXxx(event)`） | **责任链**（`fn(input, next)`） |
| 能否改写 | ❌ 只能旁观 | ✅ **能改输入、能短路** |
| 能否嵌套 | 不明确 | ✅ 明确（see 下面） |

**核心差异就一个**：Hook 是**观测**，Middleware 是**拦截 + 可改写**。

---

# 三、核心模式：`next` 函数

## 3.1 签名长什么样

```java
Flux<AgentEvent> onModelCall(
        Agent agent,                    // 当前 agent
        RuntimeContext ctx,             // 请求上下文（D2）
        ModelCallInput input,           // 本次调用的输入
        Function<ModelCallInput, Flux<AgentEvent>> next   // ← 关键
);
```

**`next` 是「继续往下走」的函数。**

调不调 `next`、调几次、传什么给它，**都由你决定**。

## 3.2 三种典型写法

**① 只观测（不改）**

```java
return next.apply(input)
        .doFinally(sig -> log("完成"));
```

**② 改输入（改写 prompt）**

```java
ModelCallInput modified = new ModelCallInput(
        trimMessages(input.messages()),   // 精简历史
        input.tools(),
        input.options(),
        input.model());
return next.apply(modified);
```

**③ 短路（不调用模型）**

```java
if (dailyQuotaExceeded()) {
    return Flux.error(new QuotaException("今日额度已用完"));
}
return next.apply(input);
```

> **这就是 Middleware 比 Hook 强的地方：② 和 ③ 旧 Hook 做不到。**

---

# 四、五个位置分别在哪

## 4.1 嵌套关系（我实测出来的）

```
onAgent                          ← 最外层，一次 call 进一次
  └─ onSystemPrompt              ← 拼 prompt 时
  └─ onModelCall #1              ← 请求模型
       ├─ (模型返回工具调用)
       └─ onActing               ← 工具执行（嵌在 onModelCall 里）
            └─ (工具执行完)
  └─ onModelCall #2              ← 带工具结果再请求一次
  └─ onSystemPrompt              ← 注意：每次 call 都重算
```

**实测日志（第二轮，带工具）**：

```
[MW/onAgent] 开始 userId=alice session=d8 msgs=1
[MW/onSystemPrompt] prompt 14 → 47 字符
[MW/onModelCall #2] 输入 4 条消息，24 个工具
[MW/onActing #1] 执行工具: echo          ← 嵌在 onModelCall 内部！
[MW/onModelCall #2] 完成，431ms
[MW/onModelCall #3] 输入 6 条消息，24 个工具
[MW/onModelCall #3] 完成，355ms
[MW/onAgent] 结束 onComplete，耗时 946ms
```

**注意那个嵌套**：

```
[MW/onModelCall #2] 输入 4 条消息
[MW/onActing #1] 执行工具: echo        ← 在 #2 完成之前
[MW/onModelCall #2] 完成，431ms
```

**`onActing` 在 `onModelCall` 的 Flux 内部触发**，不是并列的两个阶段。

**为什么**：`onModelCall` 返回的 Flux 包含了「模型响应 + 工具执行 + 再次请求模型」的整个过程。`onActing` 是这段流中间的一段。

> 这解释了 D3 讲的「一次 call 模型被调用多次」——Middleware 从外层看就是同一条 Flux。

## 4.2 五个位置的用途表

| 位置 | 频率 | 典型用途 | 能否改输入 |
| --- | --- | --- | --- |
| `onAgent` | 每次 call 1 次 | 总耗时统计、trace 埋点 | ✅ 能改 messages |
| `onSystemPrompt` | **每次 call 都重算** | 动态注入上下文、A/B 测试 prompt | ✅ 直接返回新 string |
| `onModelCall` | 每次请求模型 | **限流、计费、prompt 审计** | ✅ 能改 messages/tools |
| `onReasoning` | 每次推理 | 观察思考过程 | ✅ |
| `onActing` | 每次工具执行 | 工具白名单、审计、耗时 | ✅ 能改 toolCalls |

**`onSystemPrompt` 值得单独说**：它没有 `next`，直接返回最终字符串。所以改完立刻生效（印证 D1 讲的「改 `AGENTS.md` 不用重启」）。

---

# 五、今天的代码

```
code/day08-middleware/
└── src/main/java/course/day08/
    ├── AuditMiddleware.java   ← 五个钩子都覆写，打印日志
    └── MiddlewareDemo.java     ← 两轮对话对比
```

## 5.1 AuditMiddleware 的实现

```java
public class AuditMiddleware implements MiddlewareBase {

    @Override
    public int order() { return 100; }

    @Override
    public Flux<AgentEvent> onAgent(Agent agent, RuntimeContext ctx,
                                    AgentInput input,
                                    Function<AgentInput, Flux<AgentEvent>> next) {
        long t0 = System.nanoTime();
        System.out.printf("[MW/onAgent] 开始 userId=%s%n", ctx.getUserId());

        return next.apply(input)
                .doFinally(sig -> System.out.printf("[MW/onAgent] 结束 %s，%dms%n",
                        sig, (System.nanoTime() - t0) / 1_000_000));
    }

    @Override
    public Flux<AgentEvent> onModelCall(Agent agent, RuntimeContext ctx,
                                        ModelCallInput input,
                                        Function<ModelCallInput, Flux<AgentEvent>> next) {
        int n = modelCalls.incrementAndGet();
        System.out.printf("[MW/onModelCall #%d] 输入 %d 条消息%n", n, input.messages().size());
        return next.apply(input);
    }

    @Override
    public Mono<String> onSystemPrompt(Agent agent, RuntimeContext ctx, String prompt) {
        // 没有 next，直接返回最终字符串
        return Mono.just(prompt + "\n\n[系统提示] 当前用户: " + ctx.getUserId());
    }
}
```

## 5.2 实测输出

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
. .\tools\check-env.ps1
cd code\day08-middleware
mvn -q exec:java "-Dexec.mainClass=course.day08.MiddlewareDemo"
```

**第一轮（不需要工具）**：

```
[MW/onAgent] 开始 userId=alice session=d8 msgs=1
[MW/onSystemPrompt] prompt 14 → 47 字符
[MW/onModelCall #1] 输入 2 条消息，24 个工具
中间件是位于请求和模型之间...
[MW/onModelCall #1] 完成，887ms
[MW/onAgent] 结束 onComplete，耗时 1283ms
```

**要点**：

- `onModelCall` **只 1 次**
- `onActing` **没触发**（没有工具调用）
- `onSystemPrompt` 把 14 字符的 prompt 扩到 47

**第二轮（要工具）**：

```
[MW/onModelCall #2] 输入 4 条消息，24 个工具
[MW/onActing #1] 执行工具: echo
[MW/onModelCall #2] 完成，431ms
[MW/onModelCall #3] 输入 6 条消息，24 个工具
```

**要点**：

- `onModelCall` **2 次**（工具前后各一次，印证 D3 的「工具轮次 + 1」）
- 消息数 4 → 6，因为工具调用和结果被加进了上下文
- **工具数 24 个** —— HarnessAgent 自带一堆内置工具（`agent_spawn`、`memory_search` 等）

---

# 六、JDK 21 落点：函数式接口

## 6.1 为什么 Middleware 用 `Function` 而不是自定义接口

```java
Function<ModelCallInput, Flux<AgentEvent>> next
```

**`Function<T,R>` 是 JDK 8 就有的标准函数式接口**：

```java
@FunctionalInterface
public interface Function<T, R> {
    R apply(T t);
}
```

**用它而不是自定义 `NextHandler` 接口的理由**：

1. **零学习成本** —— 谁都认识 `Function`
2. **可组合** —— 标准接口有 `andThen`、`compose`
3. **能复用工具** —— 所有接受 `Function` 的工具类都能配合

## 6.2 `@FunctionalInterface` 是什么

一个**编译期检查**：声明这个接口只能有一个抽象方法。

```java
@FunctionalInterface
public interface QuotaChecker {
    boolean allow(String userId);
}
```

**加了这个注解**：写第二个抽象方法就编译报错。

```java
@FunctionalInterface
public interface Bad {
    void a();
    void b();   // ❌ 编译错：多个非默认方法
}
```

**价值**：保证这个接口**可以用 lambda 实现**。

```java
QuotaChecker checker = userId -> userId != null && count(userId) < 1000;
```

**不加注解也能用 lambda**（只要恰好一个抽象方法），但注解能防止别人后来加方法把它破坏掉。

## 6.3 什么时候自己定义函数式接口

**不要为「省一个类」而定义**。只在两种情况下定义：

**① 需要更明确的语义**

```java
@FunctionalInterface
public interface ToolPermissionChecker {
    PermissionDecision check(String toolName, Map<String, Object> input);
}
```

比 `BiFunction<String, Map, PermissionDecision>` 好读。

**② 需要自定义异常**

```java
@FunctionalInterface
public interface ToolCall<P, R> {
    R call(P param) throws ToolException;   // ← 标准 Function 不能抛受检异常
}
```

**判断标准**：

```
能用标准 Function/Consumer/Supplier/Predicate 表达的 → 用标准的
需要语义化名字 或 要抛受检异常 → 自己定义
```

---

# 七、一页纸总结

## 7.1 五个位置

```
onAgent          最外层，一次 call 一次
  onSystemPrompt   改 prompt（无 next，直接返回）
  onModelCall      每次请求模型  ← 限流/计费放这
    onActing       工具执行（嵌在 onModelCall 内）
  onReasoning      推理过程
```

## 7.2 四条必记

| # | 结论 |
| --- | --- |
| 1 | Middleware 是**责任链**，不是事件回调 —— 能改输入、能短路 |
| 2 | `onActing` 嵌在 `onModelCall` 内部，不是并列 |
| 3 | `onSystemPrompt` **每次 call 都重算**，所以改了立刻生效 |
| 4 | HarnessAgent 自带 24 个内置工具，注意别和你的重名 |

## 7.3 三个典型用法

```java
// 限流：在 onModelCall 里拦
if (rateLimiter.tryAcquire()) return next.apply(input);
return Flux.error(new RateLimitException("超限"));

// 审计：观测不改
return next.apply(input).doFinally(s -> log(input.messages().size(), s));

// 改 prompt：onSystemPrompt 直接返回新串
return Mono.just(prompt + "\n当前用户: " + ctx.getUserId());
```

---

# 八、动手验证

- [ ] 跑通，确认第一轮 `onModelCall` 1 次、`onActing` 0 次
- [ ] 第二轮 `onModelCall` 2 次、`onActing` 1 次
- [ ] 看懂 `onActing` 嵌在 `onModelCall` 内部

## 改一处代码（重要）

在 `onModelCall` 里加一句短路：

```java
if (input.messages().size() > 5) {
    System.out.println("[MW] 消息超过 5 条，拒绝调用");
    return Flux.error(new IllegalStateException("消息太多"));
}
```

然后跑第二轮（消息数会到 6 条）。

**观察**：第二次 `onModelCall` 直接抛错，没有真的请求模型。

**这说明什么**：

>

---

# 九、自测

1. Middleware 和旧的 Hook 体系核心区别是什么？
2. `onActing` 和 `onModelCall` 是并列还是嵌套？为什么？
3. `onSystemPrompt` 为什么没有 `next` 参数？
4. 想在「模型调用前检查额度、超了直接拒绝」，该覆写哪个方法？怎么写？
5. `@FunctionalInterface` 加了有什么作用？不加能写 lambda 吗？
6. 什么时候该自己定义函数式接口，而不是用标准 `Function`？
7. 为什么要覆写 `order()`？
8. 一轮带工具的对话，`onModelCall` 和 `onActing` 各触发几次？

---

# 十、复盘

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
git add -A
git commit -m "day08: Middleware 五个切入位置 + @FunctionalInterface"
```

---

# 附：卡住自查

| 症状 | 原因 | 解决 |
| --- | --- | --- |
| 中间件没触发 | 只 `new` 了没挂 | `.middleware(mw)` |
| `onActing` 从不触发 | 模型没调工具 | 换个明确要工具的问题 |
| 改了 prompt 没生效 | 改的是局部变量 | `onSystemPrompt` 里 `return Mono.just(新串)` |
| 多个中间件顺序不对 | 没设 `order()` | 数字小的先执行 |
| 短路后报错难查 | 只 `Flux.error` 没日志 | 加 `doOnError` 打日志 |

---

> **明天 D9**：AgentStateStore 选型 + 多租户
> 今天讲「插进执行链」，明天讲「状态存在哪」。
> JDK 21 侧：record 作主键 + `Optional` 链式处理。
