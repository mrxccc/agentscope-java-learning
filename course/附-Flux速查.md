# 附 · Flux 速查（只讲课程用到的）

> 用途：D3 / D11 学不动时回来翻这一页。
> 全文只覆盖课程实际用到的 12 个 API，不讲用不上的。

---

# 一、一句话理解

```
Flux<T> = 一条流水线，会产出 0~N 个 T
Mono<T> = 同一条流水线，但只产出 0 或 1 个 T
操作符   = 流水线上的加工站
订阅     = 按下启动按钮（不订阅，什么都不发生）
```

**三个必须记住的事实**：

1. **不订阅不执行**。`agent.streamEvents(...)` 这一行本身不发请求。
2. **每个操作符都返回新的 Flux**。所以能一直链下去，原对象不变。
3. **`block()` 是唯一让流水线真的跑起来的「同步」方式**，也是 WebFlux 里唯一不能用的。

---

# 一之一、Flux 和 Mono 的关系

**Mono 不是「同步版 Flux」，它就是元素个数为 0 或 1 的 Flux。** 惰性、可订阅、可链式，全都一样。

| | 元素个数 | 课程里的例子 |
| --- | --- | --- |
| `Flux<T>` | 0 ~ N | `streamEvents()` → 一堆事件 |
| `Mono<T>` | 0 或 1 | `call()` → 一个最终回复 |

**为什么要有两个类型**：类型本身表达意图。看到 `Mono` 就知道「最多一个」，看到 `Flux` 就知道「可能很多」，不用看文档。

## 操作符几乎通用（实测）

```java
Mono.just("hello")
    .doOnNext(s -> print("doOnNext: " + s))
    .map(String::toUpperCase)
    .flatMap(s -> Mono.just(s + "!"))
    .subscribe(s -> print("最终: " + s));
```

```
doOnNext: hello
最终: HELLO!
```

`map` / `flatMap` / `doOnNext` / `doOnError` / `onErrorResume` —— Flux 学的全能用在 Mono 上。

## 空 Mono

```java
Mono.<String>empty().subscribe(v -> ..., e -> ..., () -> print("[直接结束，没有任何元素]"));
```

```
[空 Mono：直接结束，没有任何元素]
```

不报错，不给值，就是「什么都没有」。**这就是 `flatMap` 里用 `Mono.empty()` 而不是 `null` 的原因** —— null 会抛 NPE。

## 互相转换（实测）

```java
flux.next()          // 只取第一个     → Mono<T>
flux.collectList()   // 全收成一个 List → Mono<List<T>>
flux.count()         // 收成一个 Long   → Mono<Long>
mono.flux()          // 变成 0 或 1 个   → Flux<T>
```

## 终止方法不同

```java
mono.block()       // Mono 用 block()
flux.blockLast()   // Flux 用 blockLast()
```

---

# 一之二、和 Stream API 对照

## 类比

**Stream = 分拣流水线**：货已经全堆在桌上（`List` 在内存里），机器一开从第一个分到最后一个，分完机器就报废 —— 同一个 Stream 不能再用第二次。

**Flux = 自来水管**：管子先装好（写链式代码），不拧龙头不出水（不订阅不执行）。水随时间流过来，随时能关（`cancel`），关了还能再拧开（可重复订阅）。

## 差异表

| 维度 | Stream | Flux |
| --- | --- | --- |
| 元素从哪来 | 内存里已有的集合 | 随时间到达（网络、磁盘、模型） |
| 谁驱动 | 调用线程**拉**（pull） | 数据源**推**（push） |
| 时间 | 所有元素同时在手 | 元素之间有间隔 |
| 数量 | 有限 | 0~N，**可以无限** |
| 能否重跑 | ❌ 消费一次就废 | ✅ 每次订阅重跑 |
| 能否取消 | ❌ | ✅ `cancel` 信号 |
| 出错 | 抛异常，链直接断 | `onError` 信号，可恢复 |
| 等待时 | **占着线程干等** | 不占线程 |

## 写法对照

```java
// Stream
List<String> a = Stream.of("a","bb","ccc")
        .filter(s -> s.length() > 1)
        .map(String::toUpperCase)
        .toList();          // ← 终止操作，此刻才真的跑

// Flux
Flux<String> b = Flux.just("a","bb","ccc")
        .filter(s -> s.length() > 1)
        .map(String::toUpperCase);
// 到这里什么都没发生
b.subscribe(System.out::println);   // ← 订阅才跑
```

`filter` / `map` 名字一模一样，已有的 Stream 经验大部分能直接搬。

## 三个真差别

**① 驱动者不同**：Stream 靠终止操作同步驱动，调用线程站那儿等；Flux 靠订阅异步驱动，留个电话就走。等外卖的类比：Stream 站门口干等，Flux 留电话回去干别的。

**② Flux 可重复订阅**

```java
Stream<String> s = Stream.of("a","b");
s.count();  s.count();   // 💥 stream has already been operated upon

Flux<String> f = Flux.just("a","b");
f.subscribe(System.out::println);   // 每次订阅都从头跑
f.subscribe(System.out::println);   // 没问题
```

**Flux 是「配方」，不是「结果」。** 这就是 `agent.streamEvents(...)` 那行不发请求的原因。

**③ 能取消、能无限**

```java
Flux.interval(Duration.ofSeconds(1)).take(5).subscribe(System.out::println);
```

## 为什么 AgentScope 用 Flux

agent 一次回答要等网络（模型 → 工具 → 模型）。用 Stream 调用线程全程被占着干等；用 Flux 等的时候线程被释放，能服务别的用户。

**所以 D11 的 Controller 不能 `block()`** —— 那等于把 Flux 硬掰回 Stream 的用法，把 event loop 线程占死。

---

# 二、课程用到的 12 个

## 变换类

### `map` — 一对一转换

```java
flux.map(ev -> ev.getType())          // 每个元素换成另一个值
```

进来 N 个，出去 N 个，一一对应。

**什么时候用**：想把每个元素变成别的东西。

### `flatMap` — 一对一转换，但结果是 Flux/Mono

```java
.flatMap(ev -> switch (ev) {
    case TextBlockDeltaEvent t -> Mono.just(sse("delta", t.getDelta()));
    case ToolCallStartEvent  t -> Mono.just(sse("tool",  t.getToolCallName()));
    default -> Mono.empty();          // 变成「空」，等于过滤掉
})
```

**和 `map` 的区别**：`map` 的返回值得是普通对象；`flatMap` 的返回值必须是 `Flux`/`Mono`。

**为什么 D11 用 `flatMap` 不用 `filter + map`**：`Mono.empty()` 天然表达「这个元素不要」，一步完成过滤+转换。

## 观察类（只看不改）

### `doOnNext` — 每个元素到了就做点事，不改元素

```java
.doOnNext(e -> System.out.print(((TextBlockDeltaEvent) e).getDelta()))
```

**D3 的打字机就是它**。它是「副作用」，不改变流的内容。

**和 `map` 的区别**：`doOnNext` 返回 `void`，流里的元素原样往下走；`map` 会替换元素。

### `doFinally` — 流结束时（无论正常/异常/取消）执行一次

```java
.doFinally(sig -> bodyFinished.tryEmitEmpty())     // D11 用它通知心跳停
```

`sig` 有四种：`onComplete` / `onError` / `cancel` / `onComplete`（正常）。

**关键**：它一定执行，所以适合做「清理」「通知别人我结束了」。

### `doOnCancel` — 下游取消时执行

```java
.doOnCancel(() -> run.cancel())        // D11 客户端断开时取消模型调用
```

**和 `doFinally` 的区别**：`doOnCancel` 只在取消时执行；`doFinally` 任何结束方式都执行。

### `doOnError` — 出错时看一眼，不处理

```java
.doOnError(e -> log.error("炸了", e))
```

只看不救，错误继续往下传。要救用 `onErrorResume`。

## 错误处理

### `onErrorResume` — 出错了换个流顶上

```java
.onErrorResume(e -> Flux.just(sse("error", e.getClass().getSimpleName())))
```

**D11 用它把取消的异常变成空流**：`e instanceof CancellationException ? Flux.empty() : ...`

**和 `doOnError` 的区别**：`onErrorResume` 会**替换**错误流，下游看不到异常了。

## 拼接类

### `concatWith` — 后面接一个，**前一个结束后**才开始

```java
run.stream().concatWith(Mono.just(doneEvent))
```

**顺序**：A 的全部元素 → B 的全部元素。

### `mergeWith` / `Flux.merge` — 两个流同时跑，交织输出

```java
Flux.merge(body, heartbeat)          // 正文和心跳同时发
```

**顺序**：谁先来谁先出，不保证顺序。

**⚠️ 最大的坑**：`merge` 要**所有上游都结束**才结束。混进一个无限流（如 `Flux.interval`），整个流就永不结束，**而且不报错**。

### `takeUntilOther` — 收到另一个流的信号就停

```java
Flux.interval(Duration.ofSeconds(15))
    .takeUntilOther(bodyFinished.asMono())      // body 结束，心跳也停
```

**专门用来给无限流刹车**。

## 终止类

### `block` / `blockLast` — 同步等待

```java
mono.block()            // Mono：等那一个值
flux.blockLast()        // Flux：等最后一个元素，然后返回
```

**只在 CLI / 测试 / main 里用**。WebFlux 的 Controller 里用了就是灾难（占死 event loop）。

---

# 三、一张对照表

| 想做 | 用 |
| --- | --- |
| 每个元素变成另一个值 | `map` |
| 每个元素变成 0 个或多个 | `flatMap` |
| 只看一眼，不改 | `doOnNext` |
| 结束时清理 | `doFinally` |
| 取消时清理 | `doOnCancel` |
| 出错了记日志 | `doOnError` |
| 出错了换条路 | `onErrorResume` |
| A 完了再接 B | `concatWith` |
| A 和 B 同时跑 | `merge` |
| 给无限流刹车 | `takeUntilOther` |
| 同步等结果（CLI） | `block` / `blockLast` |

---

# 四、最容易混的三对

## `map` vs `flatMap`

```java
flux.map(x -> x.length())              // 返回 int
flux.flatMap(x -> Flux.just(x.length()))  // 返回 Flux<Integer>
```

判断：**返回值是不是 Flux/Mono**。是 → `flatMap`；不是 → `map`。

`flatMap` 的名字里 "flat" 就是「把嵌套的流压平」：`Flux<Flux<T>>` → `Flux<T>`。

## `doOnNext` vs `map`

```java
.doOnNext(e -> log(e))       // 元素原样往下走，你只是看了一眼
.map(e -> e.getType())       // 元素被换掉了
```

判断：**下游拿到的东西变没变**。

## `concatWith` vs `merge`

```java
A.concatWith(B)     // A1 A2 A3 B1 B2     严格顺序
Flux.merge(A, B)    // A1 B1 A2 B2 ...    同时跑
```

判断：**B 需不需要等 A 结束**。

---

# 五、读链式代码的方法

看到一长串操作符，**从上往下读，每行问一句「这行之后，流里是什么」**。

以 D11 的 SSE 端点为例：

```java
run.stream()                                    // 流里是 AgentEvent
    .onErrorResume(CancellationException.class, e -> Flux.empty())   // 还是 AgentEvent，取消时变空
    .flatMap(ev -> switch (ev) { ... })         // 变成 ServerSentEvent
    .concatWith(Mono.fromSupplier(() -> sse("done", run.runId())))   // 末尾多一个 done
    .doFinally(sig -> bodyFinished.tryEmitEmpty())                   // 不变，只通知
```

读法：

```
第 1 行 → 流里是 AgentEvent
第 2 行 → 流里还是 AgentEvent（取消时变成空流）
第 3 行 → 流里变成 ServerSentEvent（31 种缩成 2 种）
第 4 行 → 流里是 ServerSentEvent，末尾多个 done
第 5 行 → 流里不变，只是结束时通知别人
```

**每行都问「类型变了吗」，就不会迷路。**

---

# 六、一个练习

给你这串，`final Flux<String>` 里会输出什么？

```java
Flux.just("a", "bb", "ccc")
    .filter(s -> s.length() > 1)
    .map(String::toUpperCase)
    .doOnNext(s -> System.out.println("看到: " + s))
    .concatWith(Flux.just("Z"))
```

<details>
<summary>答案</summary>

```
看到: BB
看到: CCC
最终流: [BB, CCC, Z]
```

- `filter` 去掉 `"a"`（长度 1）
- `map` 变大写 → `BB`、`CCC`
- `doOnNext` 打印，但**不改变元素**
- `concatWith` 在前两个都结束后追加 `Z`

</details>

---

# 七、不用学的

这些课程里**用不上**，别浪费时间：

`zip` / `combineLatest` / `buffer` / `window` / `groupBy` / `retryWhen` / `publishOn` / `subscribeOn` / `Schedulers` 的各种用法 / 背压策略细节。

**遇到再说。** Flux 有 100 多个操作符，常用的就十几个。
