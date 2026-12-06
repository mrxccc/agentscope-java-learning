# AgentScope Java 学习指南（2.0.5 · 面向有 Java 经验的开发者）

> 核对日期：2026-12-06
> 版本基线：**2.0.5 GA**（2026-11-14 发布，Maven Central 最新稳定版）；`2.1.0-BETA1` 已发布但不要用于生产。
> 官方文档：<https://java.agentscope.io>（中文：`/v2/zh/...`）　GitHub：<https://github.com/agentscope-ai/agentscope-java>

---

## 0. 先花 10 分钟定位：你要学的是"工程范式"，不是 API 清单

你已经有 Java 经验，所以真正需要建立的心智模型只有三层：

| 层 | 是什么 | 你什么时候用 |
| --- | --- | --- |
| **`ReActAgent`（推理内核）** | 思考 → 调工具 → 观察 → 再思考的循环，加上消息、事件、权限、中间件、状态 | 只要"一问一答 + 调工具" |
| **`HarnessAgent`（工程层）** | `ReActAgent` 的薄包装，把工作区、长期记忆、压缩、子 agent、沙箱、技能、Plan Mode 打包进一个 builder | 要跑几十分钟以上的长任务、要跨会话记住东西、要上生产 |
| **`agentscope-extensions-*`（扩展）** | 模型提供商、Redis/MySQL/OSS 存储、沙箱后端、MCP、A2A/AG-UI、Spring Boot Starter | 按需引入，不引不加载 |

三句话记住它和 LangChain4j / Spring AI 的区别：

1. **响应式内核**：核心返回 `Mono` / `Flux`（Project Reactor），不是同步阻塞；`block()` 只应出现在进程边界。
2. **Agent 实例无状态**：一个单例 agent 服务所有用户，靠 `RuntimeContext(userId, sessionId)` 定位状态槽位。这是它能水平扩展的根本原因。
3. **不是 prompt 拼装库**，而是把"上下文有界、状态可恢复、危险操作要审批、执行要隔离"当成一等公民。

### ⚠️ 版本陷阱（最容易踩的坑）

文档站有三套：`/v1`、`/v2`（稳定）、`/dev`（开发版）。网上大量中文教程写的是 **1.x**，其中这些在 2.0 里**已被删除**：

- `io.agentscope.core.pipeline.*`（Pipeline / SequentialPipeline / FanoutPipeline / **MsgHub** / Pipelines）→ 改用子 agent 系统
- 扁平 Hook 体系 → 改为 **Middleware**（`onAgent` / `onReasoning` / `onActing` / `onModelCall` / `onSystemPrompt` 五个位置）
- 模型类不再在 core 里，拆到 `agentscope-extensions-model-*`

**学习时只认 `/v2/zh/` 路径下的页面。**

---

## 1. 环境与第一次跑通（0.5 天）

### 1.1 依赖

**JDK 17 是最低要求**：官方 quickstart 写的是「需要 JDK 17 及以上版本」，`agentscope-bom` 里也是 `maven.compiler.source/target = 17`。

- **推荐 JDK 21（LTS）**：长期支持、虚拟线程可用（有大量阻塞式工具时省掉手写 `boundedElastic`）、Spring Boot 3.x 生态最成熟。
- JDK 17 完全够跑；**不要用 8 / 11**——库是按 17 编译的（class 文件版本 61），低版本 JVM 直接加载失败，不是"可能不兼容"。
- 编译建议显式钉 `release`，避免用上高于部署环境的 API：

```xml
<properties>
    <maven.compiler.release>17</maven.compiler.release>
</properties>
```

Maven 3.9+。用 BOM 管版本，别手写一堆版本号：

```xml
<properties>
    <agentscope.version>2.0.5</agentscope.version>
</properties>

<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>io.agentscope</groupId>
            <artifactId>agentscope-bom</artifactId>
            <version>${agentscope.version}</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <!-- 工程层入口：自动带入 agentscope-core -->
    <dependency>
        <groupId>io.agentscope</groupId>
        <artifactId>agentscope-harness</artifactId>
    </dependency>
    <!-- 具体模型提供商是独立模块，用哪个引哪个 -->
    <dependency>
        <groupId>io.agentscope</groupId>
        <artifactId>agentscope-extensions-model-dashscope</artifactId>
    </dependency>
</dependencies>
```

只写裸 `ReActAgent` 的话 `agentscope-core` 就够，不需要 harness。

### 1.2 API Key

`ModelRegistry` 用 `<provider>:<model>` 字符串解析模型，并自动读对应环境变量：

| provider | 环境变量 |
| --- | --- |
| `dashscope` | `DASHSCOPE_API_KEY` |
| `openai` / `deepseek` / `glm` / `kimi` / `minimax` | `OPENAI_API_KEY` / `DEEPSEEK_API_KEY` / `ZAI_API_KEY` / `MOONSHOT_API_KEY` / `MINIMAX_API_KEY` |
| `anthropic` | `ANTHROPIC_API_KEY` |
| `gemini` | `GEMINI_API_KEY` |
| `ollama` | `OLLAMA_BASE_URL`（可选，本地无 key） |

### 1.3 第一个能跑的程序（官方 quickstart，已核对）

```java
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.UserMessage;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.memory.compaction.CompactionConfig;
import java.nio.file.Paths;

public class FirstAgent {
    public static void main(String[] args) {
        HarnessAgent agent = HarnessAgent.builder()
                .name("note-taker")
                .sysPrompt("你是一个帮助用户做笔记的助手。")
                .model("dashscope:qwen-plus")          // 换厂商只改这一行
                .workspace(Paths.get(".agentscope/workspace"))
                .compaction(CompactionConfig.builder()
                        .triggerMessages(30)
                        .keepMessages(10)
                        .build())
                .build();

        RuntimeContext ctx = RuntimeContext.builder()
                .sessionId("demo-session")
                .userId("alice")
                .build();

        agent.call(new UserMessage("我叫天宇，今天准备一个关于 ReAct 的技术分享。"), ctx).block();
        agent.call(new UserMessage("我叫什么？我今天要干什么？"), ctx).block();  // 同 sessionId，自动接上
    }
}
```

**跑完必须看到的两棵树**（看不到就说明没跑对）：

```
.agentscope/workspace/                    ← 工作区（agent 的"内容"）
├── AGENTS.md                             ← 人格，改完下一轮立即生效
└── agents/note-taker/sessions/           ← 永不压缩的原始对话日志 jsonl

~/.agentscope/state/note-taker/           ← 状态存储（刻意放在工作区之外）
└── alice/demo-session/agent_state.json
```

> ✅ **过关标准**：第二轮能答出"你叫天宇，要做 ReAct 分享"；`~/.agentscope/state/` 下有 `agent_state.json`；杀掉进程重跑第二轮仍记得。

---

## 2. 核心概念：三个 API + 两张表（2 天）

### 2.1 Agent 接口只有三个动词

| 方法 | 语义 | 何时用 |
| --- | --- | --- |
| `call(msgs, ctx)` → `Mono<Msg>` | 跑完整个循环，只要最终回复 | 后台任务、批处理、非交互 |
| `streamEvents(msgs, ctx)` → `Flux<AgentEvent>` | 逐事件流出（文本增量、工具开始/结果、暂停…） | 任何有 UI 的场景 |
| `observe(msg)` → `Mono<Void>` | 只写入上下文，不触发推理 | 多 agent 互相观察 |

要取消/中断长任务，用 `prepareRun(...)` / `prepareCall(...)` 拿 `AgentRun<T>` 句柄（`runId()` / `cancel()` / `interrupt()` / `status()`），或者 `agent.interrupt(userId, sessionId)`。中断后 `AgentState` 自动保存，下次同 session 的 `call` 从中断点恢复。

### 2.2 表一：`RuntimeContext` vs `AgentState`（全书最重要的一张表）

| | `RuntimeContext` | `AgentState` |
| --- | --- | --- |
| 生命周期 | **单次 call**，调用结束即丢弃 | **跨调用/跨进程**，由 `AgentStateStore` 持久化 |
| 内容 | `tenant/userId/sessionId`、请求 id、`put(Class<T>, pojo)` 业务对象、特性开关 | 对话上下文、压缩摘要、权限规则、工具状态、Plan Mode 状态 |
| 会不会落盘 | **不会** | 会（每次 call 结束写、下次同槽位读） |
| 作用 | 告诉框架"这次是谁在说话"，并把业务对象注入到 tool / middleware | 让 agent 记得上一轮 |
| 用法 | `RuntimeContext.builder().userId(x).sessionId(y).put(OrderCtx.class, o).build()` | 在 builder 上配 `.stateStore(...)`，其余自动 |

一句话：**`RuntimeContext` 是请求作用域的 ThreadLocal 替代品，`AgentState` 是会话作用域的数据库。** 混用这两个概念，是新手最典型的翻车点。

### 2.3 表二：并发语义

- 同一 `(userId, sessionId)` 的调用**自动串行化**（不会并发写同一份状态）
- 不同 session **完全并行**
- 所以：单例 agent + 每次调用传 `RuntimeContext` = 天然的多租户服务

### 2.4 事件流：32 种类型化事件

按 `event.getType()` 分发，常用的几类：

| 事件 | 用途 |
| --- | --- |
| `TEXT_BLOCK_DELTA` | 模型流式文本片段，直接推给前端 |
| `TOOL_CALL_START` / 工具结果相关 | 展示"正在调用 xxx 工具" |
| `ToolProgressEvent` | 工具内部的进度（**只给人看，不会进 LLM 上下文**） |
| `RequireUserConfirmEvent` | 权限系统要求人工审批，循环在此暂停 |
| `RequireExternalExecutionEvent` | 工具要由外部系统/人执行 |

```java
agent.streamEvents(new UserMessage("帮我把今天的关键点列三条。"), ctx)
        .doOnNext(event -> {
            if (event.getType() == AgentEventType.TEXT_BLOCK_DELTA) {
                System.out.print(((TextBlockDeltaEvent) event).getDelta());
            } else if (event.getType() == AgentEventType.TOOL_CALL_START) {
                System.out.println("\n[tool] " + ((ToolCallStartEvent) event).getToolCallName());
            }
        })
        .blockLast();
```

> ✅ **过关标准**：能自己写一个命令行 REPL，流式打印文本 + 工具名，`Ctrl+C` 用 `AgentRun.cancel()` 而不是杀进程。能口头解释 `RuntimeContext` 和 `AgentState` 的区别。

---

## 3. 工具系统（2–3 天）—— Java 工程师的主战场

### 3.1 注解式工具（90% 的场景）

```java
public class OrderTools {

    @Tool(name = "get_order",
          description = "查询订单详情。只读，可并发调用。",
          readOnly = true, concurrencySafe = true)
    public String getOrder(
            @ToolParam(name = "orderId", description = "订单号，形如 SO-2024-001") String orderId) {
        return orderService.find(orderId).toJson();
    }
}
```

注册：`toolkit.registerTool(new OrderTools())`。

`@Tool` 关键属性：`name` / `description` / `readOnly` / `concurrencySafe` / `stateInjected` / `converter`。

**返回结果要带状态，不要靠字符串判断成败**：`ToolResultBlock.success(text)` / `ToolResultBlock.error(msg)`；`void` 返回值会变成 `(completed with no output)`。

### 3.2 杀手级特性：把 Spring Bean 直接注入进 tool

`@Tool` 方法里**没有 `@ToolParam` 注解**的参数，会被框架当作"需要注入"，按类型从 `RuntimeContext` 里取：

```java
public record UserContext(String username, String tenantId) {}

@Tool(name = "greet", description = "按用户身份打招呼")
public String greet(
        @ToolParam(name = "greeting", description = "问候语，如 Hello") String greeting, // ← 模型提供
        UserContext userCtx) {                                                          // ← 框架注入
    return greeting + ", " + userCtx.username() + "!";
}

// 调用侧
RuntimeContext ctx = RuntimeContext.builder()
        .userId("alice").sessionId("s1")
        .put(UserContext.class, new UserContext("alice", "t-001"))
        .build();
```

模型**看不到** `userCtx`，schema 里也不会出现。这等于给了你一条"安全地把租户/登录态/数据源传给工具"的通道——比在 prompt 里塞用户 id 安全一个数量级。

可注入类型（按优先级）：`ToolEmitter` → `Agent` → `AgentState` → `RuntimeContext` → 自定义 POJO。

### 3.3 什么时候才继承 `ToolBase`

需要**自定义权限决策、外部执行、复杂手写 schema** 时：

```java
public class WebSearchTool extends ToolBase {
    public WebSearchTool() {
        super(ToolBase.builder()
                .name("WebSearch")
                .description("搜索网络信息")
                .inputSchema(Map.of("type", "object",
                        "properties", Map.of("query", Map.of("type", "string")),
                        "required", List.of("query")))
                .readOnly(true).concurrencySafe(true));
    }

    @Override
    public Mono<PermissionDecision> checkPermissions(Map<String, Object> in, PermissionContextState ctx) {
        return Mono.just(PermissionDecision.allow("只读操作"));
    }

    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        String q = (String) param.getInput().get("query");
        return doSearch(q).map(t -> ToolResultBlock.builder()
                .id(param.getId()).name(getName())
                .output(List.of(TextBlock.builder().text(t).build()))
                .build());
    }
}
```

把 `.externalTool(true)` 打开就是 HITL 的基石：agent 会停下来发 `RequireExternalExecutionEvent`，等外部把结果回填。

### 3.4 Toolkit / ToolGroup / 工具搜索

- `Toolkit`：注册表。`registerTool` 的注解工具进 `"basic"` 组，**永远激活**。
- `ToolGroup`：一组工具的开关，可 `SESSION` 作用域。配合 `enableMetaTool(true)`，模型能自己用 `reset_tools` 切组。
  - ⚠️ `reset_tools` 是**全量覆盖**语义：没显式置 `true` 的组会被关掉，不是增量。
- `ToolSearchMiddleware`：工具上百个时，先给模型一个 `tool_search(query, limit)`，命中后再暴露——省上下文。
- 重名：默认 **fail-fast 抛 `IllegalStateException`**，想故意替换用 `toolkit.replaceAgentTool(tool)`。这个设计对"多团队往同一个 agent 塞工具"很关键。

### 3.5 MCP：三种连接

```java
McpClientWrapper amap = McpClientBuilder.streamableHttp()
        .name("amap")
        .url("https://mcp.amap.com/mcp?key=" + System.getenv("AMAP_API_KEY"))
        .build();
toolkit.registerMcpClient(amap).block();

// 也支持 McpClientBuilder.stdio().command(...).args(...)
// 和 McpClientBuilder.sse().url(...)
```

MCP 工具在 toolkit 里叫 `mcp__{server}__{tool}`，避免撞名。

### 3.6 参数级拦截（权限系统管不了的规则用这个）

`ToolCallInterceptor` 跑在 **schema 校验之后、真正执行之前**，能看到最终参数和调用者身份，可放行 / 拒绝 / 改写 / 审计：

```java
Toolkit toolkit = new Toolkit(ToolkitConfig.builder()
        .parallel(true)
        .interceptor(new PathSandboxInterceptor(userId -> Path.of("/data/ws", userId)))
        .build());
```

分工记牢：**工具级策略（ALLOW/ASK/DENY、人审）→ 权限系统；参数级业务规则（这个路径在不在我的租户下）→ 拦截器；批次级/事件级 → Middleware。**

> ✅ **过关标准**：把公司一个真实内部服务包成 3 个 tool（1 只读查询、1 写操作、1 需审批），写一个拦截器把越权 `userId` 的调用拒掉；模型在被拒后能自己换个参数重试。

---

## 4. 会话、状态、多租户、人机协同（2 天）

### 4.1 `AgentStateStore` 选型

| 实现 | 模块 | 用在 |
| --- | --- | --- |
| `InMemoryAgentStateStore` | core | 单测 |
| `JsonFileAgentStateStore` | core | 单机开发（Harness 默认，`~/.agentscope/state/<agentId>/`） |
| `RedisAgentStateStore` | `agentscope-extensions-redis` | **多副本生产首选**（Jedis/Lettuce/Redisson） |
| `MysqlAgentStateStore` | `agentscope-extensions-mysql` | 要落库做审计/报表 |

### 4.2 多租户：把维度拼进 `(userId, sessionId)`

存储只按二元组寻址。租户、agent 维度自己拼进去：

```java
RuntimeContext.builder()
        .userId(tenantId + ":" + userId)
        .sessionId(agentId + ":" + sessionId)
        .build();
```

### 4.3 结构化输出

```java
public record WeatherResponse(String location, String temperature, String condition) {}

Msg result = agent.call(List.of(new UserMessage("旧金山天气如何？")), WeatherResponse.class).block();
WeatherResponse w = result.getStructuredData(WeatherResponse.class);
```

框架自动选路：模型支持原生 `response_format` 就走原生（OpenAI / DashScope），否则降级成合成 `generate_response` 工具（Anthropic / Ollama）。**调用方代码不变**——这是 2.0 做得比较干净的一处。

### 4.4 HITL 完整闭环（三拍）

1. 监听暂停：`streamEvents` 里收到 `RequireUserConfirmEvent`，拿到 `getReplyId()` 和待确认的 `getToolCalls()`。
2. 构造决策：每个调用一个 `ConfirmResult(confirmed, toolCall, rules)`——可以改参数，也可以接受 `suggestedRules` 让同类调用以后自动放行。
3. 回填恢复：把结果塞进 metadata 再 `call` 一次：

```java
UserMessage resumeMsg = UserMessage.builder()
        .metadata(Map.of(Msg.METADATA_CONFIRM_RESULTS, confirmResults))
        .build();
agent.call(List.of(resumeMsg), ctx).block();
```

被拒的调用会变成 LLM 可见的错误结果，模型通常自己换路子重试。**规则会持久化到权限引擎**，这点很多教程没写。

### 4.5 Spring Boot / WebFlux 接线（示意骨架）

```java
@RestController
public class ChatController {
    private final HarnessAgent agent;   // 单例，构造注入

    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> chat(@RequestBody ChatRequest req) {
        RuntimeContext ctx = RuntimeContext.builder()
                .userId(req.userId()).sessionId(req.sessionId()).build();
        return agent.streamEvents(new UserMessage(req.text()), ctx)
                .flatMap(ev -> {
                    if (ev.getType() == AgentEventType.TEXT_BLOCK_DELTA) {
                        return Mono.just(ServerSentEvent.builder(((TextBlockDeltaEvent) ev).getDelta())
                                .event("delta").build());
                    }
                    if (ev.getType() == AgentEventType.TOOL_CALL_START) {
                        return Mono.just(ServerSentEvent.builder(((ToolCallStartEvent) ev).getToolCallName())
                                .event("tool").build());
                    }
                    return Mono.empty();
                });
    }
}
```

要点：**不要在 WebFlux 的 event loop 上 `block()`**——直接返回 `Flux`。官方 Spring Boot 示例在 `agentscope-examples/documentation` 的 `streaming/StreamingWebExample.java`。

> ✅ **过关标准**：两个用户并发聊天互不串台；重启服务后同 `sessionId` 还能接上；审批按钮能真的把执行放行/拒绝。

---

## 5. Harness 工程层（3 天）——从"能跑"到"能长跑"

### 5.1 能力清单（按需打开，不开就不加载）

| 能力 | 解决什么 | Builder 入口 |
| --- | --- | --- |
| 工作区人格 | `AGENTS.md` 就是人格，改完下一轮生效 | `.workspace(path)` |
| 状态持久化 | 跨请求/跨进程/跨副本恢复 | 默认开；`.stateStore(...)` 换实现 |
| 双层长期记忆 | 有价值事实沉淀到 `MEMORY.md` | 默认开；`.memory(...)` 定制 |
| 上下文压缩 | 上下文有界 | `.compaction(...)` |
| 大工具结果卸载 | >80K 字符的结果落盘留占位符 | `.toolResultEviction(...)` |
| 子 agent | 委派、同步/后台、自动反向通知 | `.subagent(...)` 或 `workspace/subagents/` |
| 可插拔文件系统 | 本机 / 共享存储 / 沙箱，不改代码切换 | `.filesystem(...)` |
| 沙箱 | 不可信代码隔离执行 | `.filesystem(new DockerFilesystemSpec()...)` |
| 计划模式 | 只读规划 + HITL 批准再执行 | `.enablePlanMode()` |
| 技能装配 | Git/MySQL/Nacos/classpath 技能仓库 | `.skillRepository(...)` |
| MCP + 工具白名单 | 声明式接 MCP，工具粒度 allow/deny | `workspace/tools.json` |
| Channel 路由 | 会话管理、多 agent 路由、SSE | `agent.channel(...)` |

### 5.2 Workspace 目录：把"配置"变成"文件"

```
workspace/
├── AGENTS.md                ← 人格 / 团队规范
├── MEMORY.md                ← 长期事实（每轮注入 system prompt）
├── memory/YYYY-MM-DD.md     ← 事实流水账，后台节流合并进 MEMORY.md
├── skills/<name>/SKILL.md   ← 技能（Markdown + frontmatter，按需加载）
├── subagents/*.md           ← 子 agent 规格，运行时 agent_spawn
├── tools.json               ← MCP server 与工具 allow/deny
├── plans/                   ← Plan Mode 产出的计划文件
└── agents/<agentId>/sessions/*.jsonl   ← 原始对话日志（永不压缩）
```

三条规律值得背下来：

1. **system prompt 每轮重新拼**，所以改 `AGENTS.md` / `MEMORY.md` 立刻生效，不用重启。
2. 压缩、记忆提炼、后台维护都被**节流闸门**管着，不会每轮都跑。
3. `AgentState` 的持久化是 core 的 `ReActAgent` + `AgentStateStore` 干的，Harness 不重复做。

### 5.3 子 agent

在 `workspace/subagents/*.md` 里声明，运行时模型用 `agent_spawn` / `agent_send` 调用；支持后台委派，终态通过 system-reminder 反向推送，**不需要轮询**。相比 v1 的 `Pipeline`/`MsgHub`，这是 2.0 的范式变化，别再用老写法。

### 5.4 三种文件系统模式 + `IsolationScope`

| 模式 | 提供 shell？ | 适用 |
| --- | --- | --- |
| `LocalFilesystemSpec`（默认） | ✅ 宿主 `sh -c` | 单机、可信环境 |
| `RemoteFilesystemSpec(store)` | ❌（要 shell 走沙箱） | 多副本共享记忆 |
| `SandboxFilesystemSpec`（Docker/K8s/E2B/Daytona/AgentRun） | ✅ 沙箱内 | 不可信代码、强隔离 |

`IsolationScope` 决定"谁和谁共享文件"：`SESSION`（沙箱默认）/ `USER`（Remote 默认）/ `AGENT` / `GLOBAL`。
**上线前定死，改了等于换命名空间，历史数据不会自动迁移。**

> ✅ **过关标准**：写一个 agent，你手动往 `AGENTS.md` 加一条规则，下一轮对话它就遵守；让它 spawn 一个子 agent 查资料，主 agent 不阻塞地继续干别的。

---

## 6. 上生产（3–4 天）

### 6.1 一键分布式

```java
DistributedStore store = RedisDistributedStore.fromJedis(jedis);
// 或 MysqlDistributedStore.create(dataSource) / OssDistributedStore.create(ossClient, bucket, prefix)

HarnessAgent agent = HarnessAgent.builder()
        .name("coding-assistant")
        .model("dashscope:qwen-plus")
        .workspace(workspace)
        .distributedStore(store)              // 自动注入 stateStore + snapshotSpec + executionGuard
        .filesystem(new DockerFilesystemSpec()
                .image("python:3.12-slim")
                .isolationScope(IsolationScope.USER))
        .compaction(CompactionConfig.builder().triggerMessages(50).keepMessages(20).build())
        .toolResultEviction(ToolResultEvictionConfig.defaults())
        .middlewares(List.of(new OtelTracingMiddleware()))
        .build();
```

能力矩阵（`DistributedStore` 帮你装配的四个件）：

| 能力 | Redis | MySQL/JDBC | OSS |
| --- | :-: | :-: | :-: |
| `AgentStateStore` | ✅ | ✅ | ✅ |
| `BaseStore`（工作区 KV） | ✅ | ✅ | ✅ |
| `SandboxSnapshotSpec`（沙箱快照） | ✅ | ✅ | ✅ |
| `SandboxExecutionGuard`（跨节点执行锁） | ✅ | ✅ | ❌ |

### 6.2 会被 build 期直接拦下的配置

- `filesystem(RemoteFilesystemSpec)` + 本地 `JsonFileAgentStateStore` → **抛 `IllegalStateException`**（设计如此，别想着绕过）
- `filesystem(SandboxFilesystemSpec)` + 本地 store → build 通过但打 **warning**（沙箱状态不能跨 JVM 恢复）
- `tools.json` 用了 `allow` 白名单却漏掉 `read_file` / `memory_search` / `agent_spawn` → **整套内置工具一起被砍**

### 6.3 七个真实坑（官方 "常见坑位" 整理）

1. **忘记传 `RuntimeContext`** → 所有请求共享 `defaultSessionId`，串台。
2. **用 `java.nio.Files` 写工作区** → 沙箱/Remote 模式下写错地方。永远走 `agent.getWorkspaceManager()`（builder 装配期的种子文件除外）。
3. `IsolationScope` 上线后再改 → 数据"消失"（其实是换了命名空间）。
4. OSS 当 KV 用 → `MEMORY.md` 每秒写几次，延迟和成本直接失控。**高频小 KV 用 Redis/MySQL，大快照用 OSS。**
5. `enableSkillManageTool` 开了却没配 `enableSkillPromotionGate`；生产 **严禁 `autoPromote=true`**。
6. 沙箱不配 Snapshot → 容器换节点后 `pip install` 白装、文件全丢。
7. 限流自己写：`MiddlewareBase` 的 `onModelCall` 是正确位置（参考官方 middleware 文档的限速示例）。

### 6.4 上生产 checklist

- [ ] `distributedStore(...)` 接好，`(userId, sessionId)` 带租户/agent 维度
- [ ] `IsolationScope` 与 `anonymousUserId` 定死（fallback 别用空串）
- [ ] 沙箱 + Snapshot + `SandboxExecutionGuard`
- [ ] Skill 仓库只读分发（`MysqlSkillRepository(writeable=false)` 或 `NacosSkillRepository`）
- [ ] `OtelTracingMiddleware` + OTLP exporter
- [ ] `GracefulShutdownManager`（默认注册 JVM hook）接好 SIGTERM
- [ ] 灰度：两副本滚动重启，验证在途会话能恢复

> ✅ **过关标准**：`docker compose` 起 Redis + 两个应用副本 + Nginx，杀掉正在对话的那个副本，会话在另一个副本上无缝继续。

---

## 7. 协议与生态（选学，2 天）

按需，不要一开始全学：

| 方向 | 用什么 | 场景 |
| --- | --- | --- |
| 前后端流式 | **AG-UI**（`agentscope-agui-spring-boot-starter`） | 前端已有 AG-UI 组件 |
| agent 互调 | **A2A**（client/server starter） | 跨团队、跨语言 agent 编排 |
| 标准任务 API | **Agent Protocol** | 对接通用 agent 平台 |
| 企业接入 | Nacos（注册/配置/Skill）、Higress AI 网关、Scheduler（Quartz / XXL-Job） | 已有阿里系基础设施 |
| IM 入口 | Channel 适配器：钉钉 / 飞书 / 企业微信 / GitHub / GitLab | 让 agent 在群里干活 |
| 调试 | AgentScope **Studio**（`npm i -g @agentscope/studio`） | 可视化看消息流 |
| 决策增强 | **JEV**（`agentscope-extensions-jev`） | 工具选择、执行防护、草稿审核、轨迹评估 |
| 部署形态 | **AgentScope Service**（控制面 + 数据面，K8s 部署） | 不想自己写调度/多租户平台 |

Spring Boot 用户注意：绝大多数扩展都有 `agentscope-*-spring-boot-starter`，能省掉手写装配。

---

## 8. 排期建议

### 三周版（每周 12–15 小时，能独立做项目）

| 周 | 主题 | 产出 |
| --- | --- | --- |
| W1 | 第 0–3 章 | 跑通 + 流式 REPL + 3 个业务 tool + 拦截器 |
| W2 | 第 4–5 章 | Spring Boot SSE 服务（多用户隔离、重启续聊）+ 会记忆的 agent |
| W3 | 第 6 章 | Redis + 双副本 + 沙箱，演练滚动重启与故障切换 |

### 四周版（含生产化与协议）

前三周同上，W4 做第 7 章 + 接一个真实业务系统（订单/工单/知识库任选），补观测与限流。

**如果只有 8 小时**：只做第 1 章 + 第 3.1/3.2 节 + 第 4.3 节。这四块覆盖了 80% 的日常需求。

---

## 9. 源码与示例阅读地图

**先读示例，再读 core**（core 有 1000+ 类，漫游会淹死）。

1. `agentscope-examples/documentation` —— 官方文档对应的最小可运行样例，按包名找：
   - `tool/ToolBaseExample.java`、`tool/ToolExecutionContextExample.java`（参数注入）
   - `hitl/PermissionHITLExample.java`（审批闭环）
   - `context/RuntimeContextExample.java`（上下文语义）
   - `mcp/McpStdioExample.java`、`mcp/McpStreamableHttpExample.java`
   - `skill/AgentSkillExample.java`、`skill/SkillWithToolGroupExample.java`
   - `streaming/StreamingWebExample.java`（Spring Boot）
2. `agentscope-examples/agents` —— 四个完整应用，挑一个精读：
   - `agentscope-chat`：带历史、SSE 重放、中断续跑的聊天应用（**最推荐先读这个**）
   - `agentscope-codingagent`：编码 agent，配合博客《The Second Half of Coding Agents》读
   - `agentscope-dataagent`、`agentscope-paw`
3. 最后回到 `agentscope-core`，只读这几个包：`agent`（`ReActAgent` 主循环）、`tool`、`state`、`event`、`middleware`。

---

## 10. 自检清单（能答出来就算学会）

**概念**
1. `ReActAgent` 和 `HarnessAgent` 的区别？什么时候不该用 Harness？
2. `RuntimeContext` 和 `AgentState` 分别存什么、各自生命周期？
3. 为什么 agent 实例可以是单例？同一 session 的两个并发请求会怎样？
4. `IsolationScope` 四个值分别是什么语义？

**编码**
5. 写一个只读、可并发的 `@Tool`，并把当前登录用户注入进去（不让模型看到）。
6. 工具失败了，怎么让模型知道是"失败"而不是"成功但没输出"？
7. 两个团队都要注册叫 `search` 的工具，怎么处理？
8. 怎么让 agent 输出一个强类型 record？模型不支持原生结构化输出时框架做了什么？

**运行**
9. 流式 UI 该消费哪些事件？`ToolProgressEvent` 能不能进上下文？
10. 用户点了"拒绝"，这次工具调用会怎样？接受的规则存在哪？
11. 前端断开 SSE 连接，正在跑的 agent 会停吗？怎么主动取消？

**生产**
12. 多副本部署必须换掉哪四样东西？少换一样会在哪里炸？
13. `MEMORY.md` 为什么不能放 OSS？
14. 沙箱不配 Snapshot 会发生什么？

---

## 11. 参考资料

| 内容 | 链接 |
| --- | --- |
| 中文文档首页（2.0） | <https://java.agentscope.io/v2/zh/docs> |
| 快速开始 | <https://java.agentscope.io/v2/zh/docs/quickstart> |
| 智能体（ReActAgent 全参数） | <https://java.agentscope.io/v2/zh/docs/building-blocks/agent> |
| 工具 | <https://java.agentscope.io/v2/zh/docs/building-blocks/tool> |
| 消息与事件 | <https://java.agentscope.io/v2/zh/docs/building-blocks/message-and-event> |
| Middleware | <https://java.agentscope.io/v2/zh/docs/building-blocks/middleware> |
| 权限系统 | <https://java.agentscope.io/v2/zh/docs/building-blocks/permission-system> |
| 上下文与 AgentState | <https://java.agentscope.io/v2/zh/docs/building-blocks/context> |
| Harness 架构 | <https://java.agentscope.io/v2/zh/docs/harness/architecture> |
| Workspace / Memory / Subagent / Sandbox / Skill / Plan Mode | `/v2/zh/docs/harness/*` |
| 上生产 | <https://java.agentscope.io/v2/zh/docs/others/going-to-production> |
| V1 迁移指南（判断老教程） | <https://java.agentscope.io/v2/zh/docs/change-log> |
| 集成总览（模型/MCP/协议/存储） | <https://java.agentscope.io/v2/zh/integration/overview> |
| 服务化部署（AgentScope Service） | <https://java.agentscope.io/v2/zh/service> |
| GitHub / Issues | <https://github.com/agentscope-ai/agentscope-java> |
| Maven Central | <https://repo1.maven.org/maven2/io/agentscope/> |
| 架构博客（理解设计动机） | <https://java.agentscope.io/v2/zh/blogs/agentscope-v2-explained> |

---

### 最后一句话

AgentScope Java 2.0 的难点不在 API（API 其实很少），而在**边界感**：哪些东西属于请求（`RuntimeContext`）、哪些属于会话（`AgentState`）、哪些属于工作区（文件）、哪些属于执行环境（filesystem/sandbox）。把这四层分清楚，剩下的都是配置。
