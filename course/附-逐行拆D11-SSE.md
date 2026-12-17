# 附 · 逐行拆 D11 的 SSE 端点

> 用途：Flux 看不懂时，拿这一页对着代码读。
> 代码位置：`code/day11-spring-sse/src/main/java/course/day11/ChatController.java`

---

# 一、读链式代码的唯一方法

**从上往下读，每行只问一个问题：这行之后，流里是什么类型？**

```
第 1 行 → 流里是 A
第 2 行 → 流里是 A（可能变空）
第 3 行 → 流里变成 B
...
```

类型不变的行是「观察」或「配置」，类型变了的行是「转换」。**认准类型变化，就不会迷路。**

---

# 二、开工前的六个实验（都实测过）

看懂这段代码前，先确认六个行为。这些数据是我实际跑出来的。

## 实验 1：不订阅，什么都不发生

```java
Flux<String> f = Flux.just("a", "b")
        .map(s -> { System.out.println("map 执行: " + s); return s.toUpperCase(); });
System.out.println("流已建好，但没有 map 日志");
f.subscribe(s -> System.out.println("收到: " + s));
```

```
+80210ms 流已建好，但没有 map 日志 —— 说明没执行
+80446ms 现在订阅
+80457ms  map 执行: a
+80461ms  收到: A
+80461ms  map 执行: b
+80461ms  收到: B
```

**关键**：建好流 236ms 之后才订阅，`map` 才第一次执行。

**这就是 `agent.streamEvents(...)` 那行不发请求的原因。**

## 实验 2：可重复订阅

```java
f.subscribe(...);      // 第一次
f.subscribe(...);      // 第二次
```

```
map 执行: a     ← 又执行了一遍
第二次订阅收到: A
map 执行: b
第二次订阅收到: B
```

**Flux 是配方，不是结果。** 每次订阅都从头跑一遍。

## 实验 3：`concatWith` vs `merge`

```java
Flux<String> slow = Flux.just("A1","A2").delayElements(100ms);
Flux<String> fast = Flux.just("B1","B2","B3").delayElements(50ms);
```

**`concatWith`（A 全完才 B）**：

```
+80633ms  A1
+80741ms  A2
+80805ms  B1
+80867ms  B2
+80930ms  B3
```

严格排队：A1 A2 走完，B1 才开始。

**`merge`（同时跑）**：

```
+80993ms  B1     ← 快的先出
+81041ms  A1
+81057ms  B2
+81121ms  B3
+81151ms  A2     ← 慢的最后
```

**交织输出**。这就是 `concatWith` 和 `merge` 的本质区别：**B 要不要等 A 结束**。

## 实验 4：`merge` 混入无限流必须刹车

```java
Sinks.Empty<Void> done = Sinks.empty();
Flux<String> body = Flux.just("x","y").delayElements(80ms)
        .doFinally(sig -> done.tryEmitEmpty());          // 结束时通知

Flux<String> hb = Flux.interval(30ms)
        .map(i -> "HB" + i)
        .takeUntilOther(done.asMono());                  // ← 收到信号就停

Flux.merge(body, hb).blockLast();
```

```
+81197ms  HB0
+81228ms  HB1
+81243ms  x
+81259ms  HB2
+81291ms  HB3
+81323ms  HB4
+81339ms  y
+81340ms  [流结束]      ← 没这行就是永不结束
```

**最后一行 `[流结束]` 是 `takeUntilOther` 换来的。** 去掉它，`interval` 会一直发 `HB5`、`HB6`……永远不停。

> 我在 D11 第一版就是漏了这个，`done` 事件一次都没发出去。

## 实验 5：`flatMap` + `Mono.empty()` 当过滤器

```java
Flux.just("a", "bb", "ccc")
    .flatMap(s -> s.length() > 1 ? Mono.just(s) : Mono.empty())
    .collectList()
```

```
结果: [bb, ccc]
```

`"a"` 被 `Mono.empty()` 变成「零个元素」，等于过滤掉了。**一步完成过滤+转换。**

## 实验 6：`doOnNext` 不改元素

```java
Flux.just("x", "y")
    .doOnNext(s -> print("doOnNext 看到: " + s))
    .map(s -> s + "!")
    .doOnNext(s -> print("map 之后 doOnNext 看到: " + s))
```

```
doOnNext 看到: x
map 之后 doOnNext 看到: x!
doOnNext 看到: y
map 之后 doOnNext 看到: y!
```

第一个 `doOnNext` 看到的是 `x`，第二个看到的是 `x!` —— **元素被 `map` 改了，但 `doOnNext` 自己没改任何东西。**

---

# 三、逐行拆 SSE 端点

代码（去掉注释）：

```java
@GetMapping(value = "/api/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
public Flux<ServerSentEvent<String>> chat(...) {

    RuntimeContext ctx = RuntimeContext.builder().userId(userId).sessionId(sessionId).build();

    AgentRun<AgentEvent> run = agent.prepareRun(List.of(new UserMessage(text)), ctx);

    AtomicBoolean finished = new AtomicBoolean(false);
    Sinks.Empty<Void> bodyFinished = Sinks.empty();

    Flux<ServerSentEvent<String>> body = run.stream()
            .onErrorResume(CancellationException.class, e -> Flux.empty())
            .flatMap(ev -> switch (ev) {
                case TextBlockDeltaEvent t -> Mono.just(sse("delta", t.getDelta()));
                case ToolCallStartEvent t  -> Mono.just(sse("tool",  t.getToolCallName()));
                default -> Mono.empty();
            })
            .concatWith(Mono.fromSupplier(() -> { finished.set(true); return sse("done", run.runId()); }))
            .doFinally(sig -> bodyFinished.tryEmitEmpty());

    Flux<ServerSentEvent<String>> heartbeat = Flux.interval(Duration.ofSeconds(15))
            .map(i -> ServerSentEvent.<String>builder().comment("keep-alive").build())
            .takeUntilOther(bodyFinished.asMono());

    return Flux.merge(body, heartbeat)
            .doOnCancel(() -> { if (!finished.get()) { log.info(...); run.cancel(); } })
            .doOnError(e -> { if (!(e instanceof CancellationException)) log.error(...); })
            .onErrorResume(e -> e instanceof CancellationException ? Flux.empty()
                                                                  : Flux.just(sse("error", ...)));
}
```

## 第 0 行：方法签名

```java
public Flux<ServerSentEvent<String>> chat(...)
```

**返回 `Flux` 而不是 `String`** —— 这一句就是「不 block」的全部含义。方法把管子交出去，Spring 负责拧龙头。

如果返回 `String`，你就必须 `block()` 才能拿到内容，event loop 线程当场被占死。

## 第 1–2 行：准备上下文和句柄

```java
RuntimeContext ctx = ...userId(userId).sessionId(sessionId)...;
AgentRun<AgentEvent> run = agent.prepareRun(List.of(new UserMessage(text)), ctx);
```

**这里还没有任何模型调用**（实验 1）。`prepareRun` 只是把「跑什么」记下来，给你一个句柄。

句柄的用处：`run.runId()` 打日志、`run.status()` 查状态、`run.cancel()` 中断。

## 第 3 行：`finished` 和 `bodyFinished`

```java
AtomicBoolean finished = new AtomicBoolean(false);
Sinks.Empty<Void> bodyFinished = Sinks.empty();
```

两个都是「信号灯」，不是数据。

- `finished`：给 `doOnCancel` 判断「是正常结束还是用户跑了」
- `bodyFinished`：给心跳一个「正文完了，你也停」的信号

`Sinks.empty()` 是「只会发一次信号、不带数据」的流。

## 第 4 行：`run.stream()`

```java
Flux<AgentEvent> = run.stream()
```

**流里是 `AgentEvent`**（31 种，D3 数过）。

## 第 5 行：`onErrorResume`

```java
.onErrorResume(CancellationException.class, e -> Flux.empty())
```

**类型不变**，还是 `AgentEvent`。取消时把错误流换成空流。

为什么要在最前面：取消的异常是从上游冒出来的，越早拦越好。

## 第 6 行：`flatMap`（今天的核心）

```java
.flatMap(ev -> switch (ev) {
    case TextBlockDeltaEvent t -> Mono.just(sse("delta", t.getDelta()));
    case ToolCallStartEvent t  -> Mono.just(sse("tool",  t.getToolCallName()));
    default -> Mono.empty();
})
```

**类型变了：`AgentEvent` → `ServerSentEvent<String>`。**

这是全篇唯一一处类型变化，也是今天最该看懂的一行。

拆开看：

| 部分 | 作用 |
| --- | --- |
| `flatMap` | 每个元素变成一个 Flux/Mono，然后压平 |
| `switch (ev)` | JDK 21 类型模式匹配（D3 学过） |
| `Mono.just(...)` | 变成「一个元素」 |
| `Mono.empty()` | 变成「零个元素」= 过滤掉 |
| `default -> Mono.empty()` | 其余 29 种事件全丢掉 |

**为什么不用 `filter` + `map`**：

```java
// 也能写，但要多走一趟
.filter(ev -> ev instanceof TextBlockDeltaEvent || ev instanceof ToolCallStartEvent)
.map(ev -> ...)
```

`flatMap` 一步搞定，而且以后要「一个事件拆成多条 SSE」时不用改结构（`Mono.just` 换成 `Flux.just(a, b)` 就行）。

**用 `Mono.empty()` 而不是 `null`**：Flux 里不允许 null，`Mono.empty()` 是「零个元素」的正确表达（实验 5）。

## 第 7 行：`concatWith`

```java
.concatWith(Mono.fromSupplier(() -> { finished.set(true); return sse("done", run.runId()); }))
```

**类型不变**，还是 `ServerSentEvent`，只是末尾多一个 `done`。

**为什么用 `Mono.fromSupplier` 而不是 `Mono.just`**：

```java
Mono.just(sse("done", run.runId()))          // 建流时就算好（此刻还没结束！）
Mono.fromSupplier(() -> sse("done", ...))    // 等 concatWith 真正需要时才计算
```

`run.runId()` 随时都能拿到，但 `finished.set(true)` 这个副作用**必须等到正文真的结束才执行**。用 `fromSupplier` 保证延迟执行。

> 这是个细节，但用 `just` 的话 `finished` 会在请求刚开始就被设成 true，`doOnCancel` 判断就废了。

## 第 8 行：`doFinally`

```java
.doFinally(sig -> bodyFinished.tryEmitEmpty())
```

**类型不变**。不管正文是正常结束、出错还是被取消，都会走到这里，然后点亮 `bodyFinished` 这盏灯。

`tryEmitEmpty()` 的 `try` 是因为 Sinks 只允许成功一次，重复调用返回 false 而不是抛异常。

## 第 9–11 行：心跳

```java
Flux<ServerSentEvent<String>> heartbeat = Flux.interval(Duration.ofSeconds(15))
        .map(i -> ServerSentEvent.<String>builder().comment("keep-alive").build())
        .takeUntilOther(bodyFinished.asMono());
```

**这是一个独立的流，和 body 平行存在。**

- `Flux.interval` 每 15 秒发一个 `Long`（0, 1, 2...）
- `map` 把 `Long` 变成 SSE 注释行
- `takeUntilOther` 收到 `bodyFinished` 的信号就停

**`comment()` 生成的是 `:keep-alive`**，浏览器会忽略它，但连接上有数据流动，代理就不会掐。

**为什么必须有 `takeUntilOther`**：`interval` 是无限流（实验 4）。`merge` 要所有上游都结束才结束，不刹车就永不结束。

## 第 12 行：`Flux.merge`

```java
return Flux.merge(body, heartbeat)
```

**两个流同时跑，交织输出**（实验 3）。正文的 delta 和心跳的注释行谁先到谁先出。

## 第 13–16 行：`doOnCancel`

```java
.doOnCancel(() -> {
    if (!finished.get()) {              // 不是正常结束，是用户跑了
        log.info("客户端断开，取消 run={}", run.runId());
        run.cancel();                    // 真的中断模型调用
    }
})
```

**类型不变**。这是今天最值钱的一行——不写它，用户关掉页面后模型还在生成，token 照扣。

`finished.get()` 的作用：正常结束时 `concatWith` 已经把 `finished` 设成 true，此时流的取消不算「用户跑了」，不该打日志也不该 cancel。

## 第 17–18 行：`doOnError`

```java
.doOnError(e -> {
    if (!(e instanceof CancellationException)) {
        log.error("SSE 异常 run={}", run.runId(), e);
    }
})
```

**类型不变，只看不救。** 取消不是错误，别刷 ERROR（D11 踩坑 26）。

## 第 19–21 行：最后的 `onErrorResume`

```java
.onErrorResume(e -> e instanceof CancellationException
        ? Flux.empty()
        : Flux.just(sse("error", e.getClass().getSimpleName())))
```

**兜底**：真错误变成一条 `error` 事件推给前端，让前端知道出了什么事，而不是干等。

---

# 四、整条链的类型变化

```
run.stream()                                    Flux<AgentEvent>
    .onErrorResume(...)                         Flux<AgentEvent>       ← 不变
    .flatMap(...)                               Flux<ServerSentEvent>  ← ★ 变了
    .concatWith(...)                            Flux<ServerSentEvent>  ← 不变
    .doFinally(...)                             Flux<ServerSentEvent>  ← 不变

Flux.interval(...)                              Flux<Long>
    .map(...)                                   Flux<ServerSentEvent>  ← ★ 变了
    .takeUntilOther(...)                        Flux<ServerSentEvent>  ← 不变

Flux.merge(body, heartbeat)                     Flux<ServerSentEvent>
    .doOnCancel(...)                            Flux<ServerSentEvent>  ← 不变
    .doOnError(...)                             Flux<ServerSentEvent>  ← 不变
    .onErrorResume(...)                         Flux<ServerSentEvent>  ← 不变
```

**整段代码只有两处类型变化**，其余全是「观察」或「配置」。认准这两处，剩下的都好读。

---

# 五、自测

1. `prepareRun` 那一行执行时，模型被调用了吗？为什么？
2. `flatMap` 那一行，流里的类型从什么变成了什么？
3. 为什么 `default` 分支返回 `Mono.empty()` 而不是 `null`？
4. `concatWith` 里为什么用 `Mono.fromSupplier` 而不是 `Mono.just`？
5. `takeUntilOther` 去掉会怎样？描述具体现象。
6. `doOnCancel` 里为什么要判断 `finished.get()`？

---

# 六、自测答案

**1. 调了吗？**
没有。Flux 不订阅不执行（实验 1 实测：建流 236ms 后才看到 map 执行）。`prepareRun` 只是登记「跑什么」并返回句柄。

**2. 类型变了吗？**
`Flux<AgentEvent>` → `Flux<ServerSentEvent<String>>`。这是整段代码唯一一处主流程的类型变化。

**3. 为什么 `Mono.empty()`？**
Flux 里不允许 null。`Mono.empty()` 表示「零个元素」，在 `flatMap` 里天然等于过滤掉。返回 null 会抛 `NullPointerException`。

**4. 为什么 `fromSupplier`？**
`Mono.just(...)` 在**建流时**就把参数算好了，`finished.set(true)` 会立刻执行；`fromSupplier` 等到**流真正走到这里**（正文结束）才算。前者会让 `doOnCancel` 的判断失效。

**5. 去掉 `takeUntilOther`？**
心跳是 `Flux.interval` 无限流，`merge` 要所有上游都结束才结束 → 整个流永不 complete → 前端永远等不到 `done`，一直转圈。**而且不报错。**（D11 第一版就是这个 bug）

**6. 为什么判断 `finished`？**
正常结束时 `concatWith` 已把 `finished` 设 true，此时的取消是「流自然收尾」不是「用户跑了」。不判断的话正常请求也会打「客户端断开」日志，还会白调一次 `cancel()`。
