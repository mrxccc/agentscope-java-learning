# Day 11 · Spring Boot + WebFlux SSE

> 日期：2026-12-17　预计 80 分钟
> JDK 21 落点：文本块（Text Block）+ `String.formatted()`
> 目标：把 D3 的流式能力挂到 HTTP 上，浏览器里看到字一个个蹦出来

---

# 一、30 秒看懂

```
D3：CLI 里  agent.streamEvents(...)  →  System.out.print
D11：浏览器  agent.streamEvents(...)  →  Flux<ServerSentEvent>  →  HTTP
```

**同一份事件流，换一个出口。** 今天新增的东西只有三样：

1. `Flux<AgentEvent>` → `Flux<ServerSentEvent>` 的映射
2. **不能 `block()`**（D3 的 REPL 里到处是 `.blockLast()`，这里一个都不能有）
3. 客户端断开时要 `run.cancel()`

---

# 二、为什么是 SSE 不是 WebSocket

| | SSE | WebSocket |
| --- | --- | --- |
| 方向 | 服务器 → 客户端单向 | 双向 |
| 协议 | 就是 HTTP，`text/event-stream` | 要 Upgrade 握手 |
| 断线重连 | 浏览器 `EventSource` **自动重连** | 自己写 |
| 代理/网关 | 当普通 HTTP 过 | 常被拦或要专门配置 |
| 适合 | **聊天流式输出**（正好是我们） | 协同编辑、游戏 |

聊天场景客户端只发一次请求（问题），后面全是服务器推。**单向就够，SSE 更省事**。

**SSE 的报文长这样**，纯文本：

```
event:delta
data:Re

event:delta
data:Act
```

- 一行 `event:` 是事件名，前端 `addEventListener('delta', ...)` 收
- 一行 `data:` 是内容，**换行必须拆成多行 data:**
- 空行分隔两个事件

> 这就是为什么不能直接把整段文本塞进 `data:` —— 文本里有换行，前端只收到第一行。
> `ServerSentEvent.builder()` 帮你处理了这件事。

---

# 三、三个必学点

## 3.1 事件映射：只推两种，其余丢掉

`streamEvents()` 有 31 种事件（D3 数过），但前端只需要两种：

```java
.flatMap(ev -> switch (ev) {
    case TextBlockDeltaEvent t -> Mono.just(sse("delta", t.getDelta()));
    case ToolCallStartEvent  t -> Mono.just(sse("tool",  t.getToolCallName()));
    default -> Mono.empty();       // ← 其余 29 种，不推
})
```

**为什么用 `flatMap` + `Mono.empty()` 而不是 `filter` + `map`？**

`filter` + `map` 也行，但 `flatMap` 一步搞定「过滤 + 变换」，且以后要一个事件拆成多条 SSE 时不用改结构。

**别把 31 种全推给前端**。理由：
- 带宽：一次回答 71 个 delta，加上中间态事件能翻三倍
- 前端复杂度：前端要认识 31 种事件名，等于把后端内部结构暴露成 API 契约
- 泄密：`ToolResultTextDeltaEvent` 里可能带工具返回的敏感内容

> **设计原则**：事件流是内部实现，SSE 事件名是对外契约。中间要有一层翻译，不要直通。

## 3.2 不许 block —— 这是今天最容易犯的错

D3 的 REPL 这么写是**对的**：

```java
agent.streamEvents(msg, ctx)
     .doOnNext(e -> render(e))
     .blockLast();          // CLI 主线程，阻塞没关系
```

搬到 WebFlux 里就**是灾难**：

```java
@GetMapping("/api/chat")
public String chat(...) {
    StringBuilder sb = new StringBuilder();
    agent.streamEvents(msg, ctx).doOnNext(...).blockLast();   // ❌
    return sb.toString();
}
```

**为什么错**：

```
Netty event loop 默认 = CPU 逻辑核数（本机 16 核 → 16 个，懒启动）
    ↓
一个 block() 占住一个 event loop 线程
    ↓
16 个并发请求就把所有 event loop 线程占满
    ↓
第 17 个请求连 TCP 都 accept 不了 —— 不是变慢，是整个服务假死
```

而且这个错**不会报错**，压测才会暴露。这是 WebFlux 最经典的坑。

**正确写法**：方法直接返回 `Flux`，让 Spring 去订阅。

```java
@GetMapping(value = "/api/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
public Flux<ServerSentEvent<String>> chat(...) {
    return agent.prepareRun(...).stream()      // 直接返回，全程不订阅
                .flatMap(...);
}
```

**判断标准**：Controller 方法体里出现 `.block()` / `.blockLast()` / `.toIterable()`，就是错的。

## 3.3 客户端断开必须取消

这是**会真花钱**的一条。

用户关掉标签页，HTTP 连接断了。但服务端那个 `Flux` 如果还在跑，模型还在生成 —— **token 照扣**。

先看**不处理会怎样**（我在代码里注释掉 `doOnCancel` 实测过）：

```
用户断开 → 连接没了 → 但 run 状态还是 RUNNING
→ 模型继续输出 → 输出没人接 → 白烧 token 直到自然结束
```

**正确做法**：用 `prepareRun` 而不是 `streamEvents`。

```java
AgentRun<AgentEvent> run = agent.prepareRun(List.of(new UserMessage(text)), ctx);
...
return run.stream()
        .doOnCancel(() -> {
            if (!finished.get()) {
                log.info("客户端断开，取消 run={}", run.runId());
                run.cancel();              // ← 这一句真的会中断模型调用
            }
        });
```

**`streamEvents` vs `prepareRun` 的区别**：

| | `streamEvents` | `prepareRun` |
| --- | --- | --- |
| 返回 | `Flux<AgentEvent>` | `AgentRun<AgentEvent>` |
| 能取消吗 | 只能靠取消订阅（不一定传到模型层） | **有句柄，`run.cancel()` 确定生效** |
| 能查状态吗 | 不能 | `run.status()` |
| 能拿 runId 吗 | 不能 | `run.runId()` |

**实测证据**：我 curl 连上去 2 秒后强杀，服务端日志立刻出现

```
21:52:05 INFO  c.d.ChatController - 客户端断开，取消 run=3aca7dda-974e-4729-a5e9-d138074ed6ad
```

并且**再没有后续 delta 产生** —— 模型调用真的被中断了。

---

# 四、心跳：不写会怎样

长连接有个隐形杀手：**中间代理会掐掉长时间没数据的连接**。

- Nginx 默认 `proxy_read_timeout 60s`
- 阿里云 SLB 默认空闲 60s
- 有些企业网关 30s

模型想 40 秒（复杂推理），连接就被掐了，前端看到的是「莫名其妙断了」。

**解法**：定期发一个 SSE **注释行**（`:` 开头，浏览器会忽略，但能保活）。

```java
Flux<ServerSentEvent<String>> heartbeat = Flux.interval(Duration.ofSeconds(15))
        .map(i -> ServerSentEvent.<String>builder().comment("keep-alive").build());
```

## ⚠️ 这里我踩了一个坑，值得单独讲

第一版我写的是：

```java
return run.stream()
        .mergeWith(heartbeat)          // ← 错
        .concatWith(doneEvent);
```

**现象**：`done` 事件永远不发，前端一直转圈。

**原因**：`Flux.mergeWith` 要**两个流都结束**才结束。而 `Flux.interval` 是**无限流**，永远不会结束 —— 于是整个流永远不 complete，`concatWith` 的 `done` 永远等不到。

**修法**：给心跳一个终止信号。

```java
Sinks.Empty<Void> bodyFinished = Sinks.empty();

Flux<...> body = run.stream()
        .concatWith(Mono.fromSupplier(() -> sse("done", run.runId())))
        .doFinally(sig -> bodyFinished.tryEmitEmpty());     // 主流程结束 → 通知心跳

Flux<...> heartbeat = Flux.interval(Duration.ofSeconds(15))
        .map(...)
        .takeUntilOther(bodyFinished.asMono());             // ← 收到信号就停

return Flux.merge(body, heartbeat);
```

**教训**：`merge` 的语义是「都结束才结束」。合并无限流之前先问自己：它靠什么停？

---

# 五、JDK 21 落点：文本块 + `formatted()`

前端页面我写成了 Java 里的常量，用文本块存。

## 5.1 文本块解决什么

JDK 15 之前拼 HTML：

```java
String html = "<html>\n"
        + "  <head><title>Chat</title></head>\n"
        + "  <body>\n"
        + "    <div id=\"log\"></div>\n"       // 引号要转义
        + "  </body>\n"
        + "</html>\n";
```

每个换行要写 `\n`，每个 `"` 要写 `\"`，缩进靠手工空格。

JDK 15+ 文本块：

```java
String html = """
        <html>
          <head><title>Chat</title></head>
          <body>
            <div id="log"></div>
          </body>
        </html>
        """;
```

**换行是真的换行，引号不用转义。**

## 5.2 三个真会踩的坑

### 坑 1：`%` 必须写成 `%%`

`String.formatted()` 底层是 `Formatter`，`%` 是格式符开头。CSS 里满屏都是 `%`：

```java
private static final String TEMPLATE = """
        input { width: 100%%; }      // ← 写 100% 会抛异常
        """;
```

不写双百分号会得到：

```
java.util.UnknownFormatConversionException: Conversion = ';'
```

**这个报错信息极不直观** —— 它说 `';'` 有问题，实际是 `100%;` 里的 `%` 被当成了格式符。

### 坑 2：缩进基准由结尾的 `"""` 决定

```java
String a = """
        line1
        line2
        """;            // 结尾 """ 在 8 格，内容缩进按 8 格裁
```

```java
String b = """
        line1
        line2
""";                    // 结尾 """ 在 0 格，内容保留 8 格缩进
```

`a` 里没有前导空格，`b` 里每行有 8 个空格。**生成 HTML 时这个差异肉眼看不出来，但会让 diff 变得很难看**。

### 坑 3：文本块不是模板引擎

```java
String t = """
        Hello ${name}       // ← 不会替换，原样输出
        """;
```

没有 `${}` 语法。要么 `formatted()`，要么自己 `replace()`。D12 讲 AGENTS.md 模板时还会碰到这个。

## 5.3 `formatted()` 怎么用

```java
static final String HTML = TEMPLATE.formatted(USER, SESSION, quoted(USER), quoted(SESSION));
```

按顺序对应模板里的 `%s`。**参数个数必须和 `%s` 数量一致**，多了少了都运行时抛异常（不是编译期）。

**我加了个小工具方法**，因为 JS 里的字符串字面量要带引号：

```java
private static String quoted(String s) {
    return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
}
```

这样模板里写 `const userId = %s`，传进去就是 `const userId = "alice"`。省得模板里到处是 `'%s'` 这种易错写法。

## 5.4 实测输出

访问 `http://localhost:8080/`，页面源码里能看到：

```html
<input type="text" ... style="width: 100%; ...">      ← %% 变成了 %
<p class="meta">user=alice　session=d11-demo</p>       ← %s 被替换
const userId = "alice", sessionId = "d11-demo";        ← quoted() 加了引号
```

---

# 六、完整链路

```
浏览器 EventSource
    │  GET /api/chat?userId=alice&sessionId=d11-demo&text=...
    ↓
ChatController.chat()                          ← 不订阅，只组装 Flux
    │  agent.prepareRun(...)  → AgentRun 句柄
    ↓
run.stream()  →  Flux<AgentEvent>（31 种）
    │  flatMap + switch：只留 delta / tool
    ↓
Flux<ServerSentEvent<String>>
    │  merge(heartbeat)
    │  doOnCancel → run.cancel()
    ↓
Spring WebFlux 编码成 text/event-stream
    ↓
Netty 一个 chunk 一个 chunk 发出去
    ↓
浏览器 addEventListener('delta') 逐字 append
```

**关键点**：整条链路没有一个地方「等结果攒完」，所以首字节才快。

---

# 七、实测数据

## 7.1 首字节延迟：SSE vs 阻塞

同一个问题，两个端点：

| 端点 | 首字节 | 说明 |
| --- | --- | --- |
| `/api/chat`（SSE） | **311 ms** | 第一个 delta 到就能显示 |
| `/api/chat-blocking`（`Mono` + JSON） | **967 ms** | 要等全文生成完 |

**3 倍差距**，而且回答越长差距越大（阻塞版是「全文时间」，SSE 版是「首 token 时间」）。

> 注意：阻塞端点这里用的是 `Mono`，**不是 `block()`** —— WebFlux 里返回 `Mono` 也是响应式的，只是不流式。真正的错误是在 Controller 里 `block()`。

## 7.2 一次回答的 delta 数

```
event:delta    71
event:done      1
```

71 个 delta，就是浏览器里 71 次 append。这就是打字机效果的物理基础（D3 里测的是 47 个，不同问题数量不同）。

## 7.3 多用户隔离

```
A: alice 说「我叫天宇，记住」
B: bob  问「我叫什么」    → 你还没告诉过我你的名字
C: alice 问「我叫什么」    → 你叫天宇
```

bob 看不到 alice 的记忆。**因为 agent 是单例，但状态按 `RuntimeContext(userId, sessionId)` 分槽**（D2 的核心）。

## 7.4 重启续聊

停掉进程 → 重新 `mvn spring-boot:run` → 同一个 `userId=alice&sessionId=iso` 再问：

```
你叫天宇。
```

**状态落了盘，重启不丢**（D2 的 `AgentStateStore`）。

---

# 八、一个反直觉的发现：取消会产生「假异常」

处理好 `doOnCancel` 之后，日志里冒出一条：

```
ERROR r.c.p.Operators - Operator called default onErrorDropped
java.io.UncheckedIOException: java.io.IOException: java.lang.InterruptedException
```

**为什么**：

```
run.cancel()
    ↓ 中断模型 HTTP 客户端里正在阻塞的 read()
java.net.http 抛 InterruptedException
    ↓ 包成 IOException → UncheckedIOException
    ↓ 此时订阅者（HTTP 连接）已经走了，没人接这个错误
Reactor 只好 "dropped" 它 → 打 ERROR
```

**这是取消的必然产物，不是 bug。** 但线上它会变成假告警，把真正的 ERROR 淹掉。

**解法**：全局降级这一类，其余照常报错。

```java
@PostConstruct
void quietCancellationNoise() {
    Hooks.onErrorDropped(e -> {
        if (causedByInterrupt(e)) {
            log.debug("取消产生的已丢弃异常: {}", e);
        } else {
            log.error("未处理的 Reactor 异常被丢弃", e);   // 别把真的错误也吞了
        }
    });
}

private static boolean causedByInterrupt(Throwable e) {
    for (Throwable t = e; t != null; t = t.getCause()) {     // ← 沿整条链找
        if (t instanceof InterruptedException
                || t instanceof CancellationException
                || t instanceof InterruptedIOException) return true;
        if (t.getCause() == t) break;
    }
    return false;
}
```

> **我第一次写错了**：只查了 `e.getCause()` 一层，实际是两层
> （`UncheckedIOException → IOException → InterruptedException`），所以没匹配上。
> **教训**：判断异常类型永远要遍历整条 cause 链，不要假设深度。

改完之后日志干净了：

```
21:55:55 INFO  c.d.ChatController - 客户端断开，取消 run=1a5e9182-...
（再无 ERROR）
```

---

# 九、依赖版本冲突（必读）

## 9.1 冲突是什么

```
AgentScope 2.0.5  需要 reactor-core 3.8.2
Spring Boot 3.3.7 BOM 管着 reactor-core 3.6.x
```

谁赢？**看 dependencyManagement 的顺序**。Spring Boot parent 先导入自己的 BOM，AgentScope 的 BOM 在后面 —— 结果 reactor 被降到 3.6.x，然后 AgentScope 用了 3.8 才有的 API，运行时报 `NoSuchMethodError`。

## 9.2 解法

在 `properties` 里显式抬高，并**直接声明依赖**：

```xml
<properties>
    <reactor.version>3.8.2</reactor.version>
</properties>

<dependencies>
    <dependency>
        <groupId>io.projectreactor</groupId>
        <artifactId>reactor-core</artifactId>
        <version>${reactor.version}</version>     <!-- 直接写版本，压过 BOM -->
    </dependency>
</dependencies>
```

## 9.3 怎么确认没冲突

```powershell
mvn -q dependency:tree "-Dincludes=io.projectreactor:reactor-core"
```

要看到 `3.8.2`，不是 `3.6.x`。

**这个坑的特征**：编译通过，启动报错或运行到某个分支才炸。比编译错误难查得多。

---

# 十、动手验证

## 第 1 步：编译

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
. .\tools\check-env.ps1
cd code\day11-spring-sse
mvn -q compile
```

## 第 2 步：起服务

**注意**：需要 `DEEPSEEK_API_KEY`。新窗口才拿得到用户级环境变量（老问题）。

```powershell
$env:DEEPSEEK_API_KEY = [Environment]::GetEnvironmentVariable("DEEPSEEK_API_KEY","User")
mvn -q spring-boot:run
```

看到 `Netty started on port 8080` 就是起来了。

## 第 3 步：浏览器看流式

打开 http://localhost:8080 ，输入「用三句话介绍 ReAct」。

**验收**：文字是一个个蹦出来的，不是整段出现。

## 第 4 步：命令行看原始报文

新开一个窗口：

```powershell
curl.exe -N "http://localhost:8080/api/chat?userId=alice&sessionId=demo&text=你好"
```

`-N` 是禁用缓冲，不加看不到流式。要看到一行行 `event:delta` / `data:xxx`。

## 第 5 步：验证断开取消（今天最重要的一次观察）

```powershell
curl.exe -N --max-time 2 "http://localhost:8080/api/chat?userId=alice&sessionId=cut&text=用十句话介绍ReAct"
```

2 秒后强制断开，然后看**服务端那个窗口**的日志：

```
INFO  c.d.ChatController - 客户端断开，取消 run=xxxxx
```

**要确认两件事**：
1. 有这行日志
2. 之后**没有**新的 delta 产生

## 第 6 步：改一处代码（理解心跳坑）

把 `ChatController` 里心跳那段的 `.takeUntilOther(bodyFinished.asMono())` 删掉，重启，再请求一次。

**观察**：`done` 事件还发得出来吗？前端会不会一直转圈？

>

---

# 十一、自测

1. 为什么聊天用 SSE 而不是 WebSocket？各举一个必须用对方的场景。
2. Controller 里为什么不能 `.block()`？本机（16 核）大概第几个并发请求会假死？
3. `streamEvents` 和 `prepareRun` 该用哪个？为什么？
4. 客户端断开不取消会发生什么？损失是什么？
5. 为什么不能把 31 种事件全推给前端？至少说两个理由。
6. 心跳为什么要写？不写会怎样？`Flux.merge` 合并无限流要注意什么？
7. 文本块里 CSS 的 `width: 100%` 要写成什么？写错报什么错？
8. 文本块的缩进由什么决定？
9. 为什么 `run.cancel()` 会产生 `onErrorDropped`？该怎么处理才不掩盖真错误？

---

# 十二、自测答案

> 每题 3–5 行。带 ✅ 的是本课实测过的，带 💭 的是推断。

**1. 为什么 SSE？**
聊天是单向推流（客户端只发一次问题），SSE 就是普通 HTTP，`EventSource` 还自带断线重连。
必须 WebSocket：协同编辑、在线游戏（双向高频）。必须 SSE：通知、行情、日志广播（单向）。

**2. 为什么不能 block？**
Netty event loop 默认 = CPU 逻辑核数。本机 16 核，实测并发打满时正好 16 个 `reactor-http-nio` 线程。✅
一个 `block()` 占死一个线程，第 17 个请求连 TCP 都 accept 不了 —— 服务假死，且**不报错**，只有压测才暴露。
注意 event loop 是懒启动的：空闲时只有 1 个线程，压上来才涨到上限。✅

**3. 用哪个？**
`prepareRun`。它返回 `AgentRun` 句柄，有 `runId()` / `status()` / `cancel()`。
`streamEvents` 只能靠取消订阅，不保证传到模型层，也拿不到 runId 打日志。
实测：`run.cancel()` 后服务端立刻停止产生 delta。✅

**4. 断开不取消会怎样？**
run 还是 RUNNING，模型继续生成，输出没人接，**token 照扣**到自然结束。
损失两样：钱，和被占住的并发槽位（长回答可能占几十秒）。
SSE 场景下这个损失是默认发生的 —— 不写 `doOnCancel` 就一定有。✅

**5. 为什么不全推 31 种？**
① 带宽：一次回答 71 个 delta，全推能翻三倍；② 前端要认识 31 个事件名，内部结构就变成对外契约，以后改不动；③ `ToolResultTextDeltaEvent` 可能带工具返回的敏感数据。💭
原则：事件流是内部实现，SSE 事件名是对外契约，中间必须有翻译层。

**6. 心跳为什么写？**
中间代理会掐空闲长连接：Nginx `proxy_read_timeout` 60s、阿里云 SLB 60s、有的网关 30s。
合并无限流要注意：`merge` 要**所有上游都结束**才结束。`Flux.interval` 永不结束，所以必须 `takeUntilOther(bodyFinished)` 给它终止信号。
否则 `concatWith` 的 `done` 永远发不出 —— 实测：修复前 `done` 0 个，修复后 1 个。✅

**7. `%` 怎么写？**
写 `100%%`。写单个 `%` 抛 `UnknownFormatConversionException: Conversion = ';'`（实测）。✅
报错指向 `%` **后面**那个字符，完全不提 `%`，所以看到这个异常先全文搜 `%`。
另外参数个数不匹配是**运行期**报错：`MissingFormatArgumentException: Format specifier '%s'`（实测）。✅

**8. 缩进由什么决定？**
结尾 `"""` 那一行的位置。它左边的空格数就是公共缩进基准，内容里少于这个数的空格被裁掉，多出来的保留。
所以 `"""` 顶格写，内容就会带着缩进输出；对齐写才干净。

**9. 为什么 onErrorDropped？**
`cancel()` 中断了模型 HTTP 客户端里阻塞的 read，`java.net.http` 抛 `InterruptedException` → `IOException` → `UncheckedIOException`（三层）。✅
此时订阅者已走，异常无人接收，Reactor 只能 dropped 并打 ERROR。
处理：`Hooks.onErrorDropped` 里**沿整条 cause 链**找这三类，命中降级 DEBUG，其余照常 ERROR —— 别把真错误一起吞了。

---

# 十三、复盘

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
notepad notes\day11-复盘.md
```

填完：

```powershell
git add -A
git commit -m "day11: Spring Boot SSE + 断开取消 + 文本块模板"
```

---

# 附：卡住自查

| 症状 | 原因 | 解决 |
| --- | --- | --- |
| `UnknownFormatConversionException` | 模板里有单个 `%` | CSS 的 `100%` 改 `100%%` |
| 启动报 `NoSuchMethodError` | reactor 被 Boot BOM 降级 | 显式声明 `reactor-core` 版本 |
| 页面能开但没输出 | 没设 key / key 是旧窗口的 | 新窗口重设 `DEEPSEEK_API_KEY` |
| 前端收不到完整文本 | `data:` 里的换行没拆 | 用 `ServerSentEvent.builder().data()`，别手拼 |
| 一直转圈不结束 | 心跳无限流拖住了 merge | `takeUntilOther(bodyFinished)` |
| 断开后日志刷 ERROR | `cancel()` 的必然产物 | `Hooks.onErrorDropped` 过滤，别吞真错误 |
| `curl` 看不到流式 | 没加 `-N` | `curl.exe -N` |
| 端口占用 | 上次进程没退 | `Get-NetTCPConnection -LocalPort 8080` 找到 PID 再 kill |

---

> **明天 D12**：Harness 工作区 / 记忆 / 压缩
> 今天服务能跑了，但 agent 的「人格」还写死在代码里。
> 明天把它挪到 `AGENTS.md`，改文件就能改人格 —— 文本块模板正好接着用。
