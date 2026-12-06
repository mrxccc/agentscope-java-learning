# Day 1 · 环境、心智模型、跑通第一个 Agent

> 日期：2026-12-07（周一）
> 对应指南：§0 定位 + §1 环境与第一次跑通
> 目标：**今晚结束时，你亲手跑出一个能记住上一轮对话的 agent，并且看懂它落下的两棵树。**

---

## 0. 开课前 3 分钟：先建心智模型

AgentScope Java 2.0 只有三层，你现在只需要认清这三层：

| 层 | 类 | 一句话 |
| --- | --- | --- |
| 推理内核 | `ReActAgent` | 思考 → 调工具 → 观察 → 再思考 的循环 |
| 工程外壳 | `HarnessAgent` | 把工作区、记忆、压缩、子 agent、沙箱打包成 builder |
| 扩展 | `agentscope-extensions-*` | 模型厂商、存储、MCP、协议，用哪个引哪个 |

**今天你只碰 `HarnessAgent`**，因为它是官方 quickstart 的入口，也是后面 20 天的主线。

### 和 LangChain4j / Spring AI 的三个本质区别

1. **响应式内核**：核心方法返回 `Mono` / `Flux`（Project Reactor）。`block()` 只允许出现在进程边界（`main`、测试），**绝不允许出现在 WebFlux 的 event loop 上**。
2. **Agent 实例无状态**：一个单例 agent 服务所有用户，靠 `RuntimeContext(userId, sessionId)` 定位「这次是谁在说话」。这是它能水平扩展的根本原因。
3. **不是 prompt 拼装库**：它把「上下文有界、状态可恢复、危险操作要审批、执行要隔离」当一等公民。

> 记住一句话：**你不是在调 LLM，你是在给 LLM 配一个受控的执行环境。**

### ⚠️ 今天必须建立的防坑意识

网上大量中文教程写的是 **1.x**，下面这些东西在 2.0 里已经被删了：

- `io.agentscope.core.pipeline.*`（Pipeline / MsgHub / FanoutPipeline）→ 改用子 agent
- 扁平 Hook 体系 → 改成 **Middleware**（`onAgent`/`onReasoning`/`onActing`/`onModelCall`/`onSystemPrompt`）
- 模型类从 core 拆到 `agentscope-extensions-model-*`

**规则：只认 `java.agentscope.io/v2/zh/` 路径下的页面。看到 `pipeline`、`MsgHub`、`Hook` 字样的教程，直接关掉。**

---

## 1. 环境核对（5 分钟）

你的机器我已经查过了：

```
git  2.32.0
JDK  17.0.12 LTS   ← 满足要求（最低 17）
Maven 3.6.3        ← 官方建议 3.9+，3.6.3 能跑
```

**你现在只需要做一件事：确认 `java -version` 输出的是 17。**

```powershell
java -version
mvn -v
```

如果 `mvn -v` 里 "Java version" 不是 17，说明 `JAVA_HOME` 指错了，先修这个，别往下走。

### 版本陷阱：BOM 里最新的不是稳定版

我刚查了 Maven Central 的 `agentscope-bom`：

```
<latest>2.1.0-BETA1</latest>     ← 不要用
<release>2.1.0-BETA1</release>   ← 不要用
...
<version>2.0.5</version>          ← ✅ 用这个
```

**永远显式钉 `2.0.5`，不要让 Maven 帮你选「最新」。** 这是今晚第一个容易踩的坑。

---

## 2. 建项目（10 分钟）

项目已经在 `code/day01-first-agent/` 建好了，你只需要理解它的结构：

```
code/day01-first-agent/
├── pom.xml
└── src/main/java/course/day01/FirstAgent.java
```

### pom.xml 的关键三块

```xml
<properties>
    <maven.compiler.release>17</maven.compiler.release>  <!-- ① 显式钉 release -->
    <agentscope.version>2.0.5</agentscope.version>
</properties>

<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>io.agentscope</groupId>
            <artifactId>agentscope-bom</artifactId>     <!-- ② BOM 管版本号 -->
            <version>${agentscope.version}</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <dependency>
        <groupId>io.agentscope</groupId>
        <artifactId>agentscope-harness</artifactId>     <!-- ③ 自动带入 core -->
    </dependency>
    <dependency>
        <groupId>io.agentscope</groupId>
        <artifactId>agentscope-extensions-model-dashscope</artifactId>
    </dependency>
</dependencies>
```

三个点请自己想清楚：

1. **为什么钉 `release` 而不是 `source/target`？** —— `release` 会同时校验 API 可用性，防止你用了 JDK 21 的 API 却部署在 17 上。
2. **为什么用 BOM？** —— `agentscope-harness` 和 `agentscope-core` 版本必须一致，手写两遍版本号迟早对不上。
3. **为什么模型要单独引？** —— 2.0 把模型拆出去了，你不用 DashScope 就不引它，不会平白多一堆依赖。

---

## 3. API Key（10 分钟）

`ModelRegistry` 用 `"<provider>:<model>"` 字符串解析模型，并**自动读环境变量**：

| provider | 环境变量 |
| --- | --- |
| `dashscope` | `DASHSCOPE_API_KEY` |
| `openai` / `deepseek` / `glm` / `kimi` / `minimax` | `OPENAI_API_KEY` / `DEEPSEEK_API_KEY` / `ZHIPUAI_API_KEY` / `MOONSHOT_API_KEY` / `MINIMAX_API_KEY` |
| `anthropic` | `ANTHROPIC_API_KEY` |
| `gemini` | `GEMINI_API_KEY` |
| `ollama` | `OLLAMA_BASE_URL`（本地无 key） |

**今晚你需要有一个能用的 key。** 三种选择：

- 有 DashScope（阿里百炼）key → 用 `dashscope:qwen-plus`，最稳
- 有 DeepSeek key → `deepseek:deepseek-chat`，便宜
- 都没有 → 本地装 Ollama 跑 `ollama:qwen2.5:7b`，不用 key 但慢

设环境变量（PowerShell，只在当前窗口有效）：

```powershell
$env:DASHSCOPE_API_KEY = "sk-xxxx"
```

**永久设置（推荐，别每次重设）：**

```powershell
[Environment]::SetEnvironmentVariable("DASHSCOPE_API_KEY", "sk-xxxx", "User")
```

> 🔒 这个 key 直接输在你自己终端里，不用发给我。发给我我也不会存。

---

## 4. 跑通第一个 Agent（25 分钟）

代码在 `code/day01-first-agent/src/main/java/course/day01/FirstAgent.java`，核心只有 20 行：

```java
HarnessAgent agent = HarnessAgent.builder()
        .name("note-taker")
        .sysPrompt("你是一个帮助用户做笔记的助手。")
        .model("dashscope:qwen-plus")              // 换厂商只改这一行
        .workspace(Paths.get(".agentscope/workspace"))
        .compaction(CompactionConfig.builder()      // 上下文有界
                .triggerMessages(30)
                .keepMessages(10)
                .build())
        .build();

RuntimeContext ctx = RuntimeContext.builder()
        .sessionId("demo-session")                  // ← 会话槽位
        .userId("alice")                            // ← 用户槽位
        .build();

agent.call(new UserMessage("我叫天宇，今天准备一个关于 ReAct 的技术分享。"), ctx).block();
agent.call(new UserMessage("我叫什么？我今天要干什么？"), ctx).block();
```

### 读这段代码要抓的四个点

| 位置 | 含义 | 后面哪天会深入 |
| --- | --- | --- |
| `.workspace(...)` | agent 的「内容」放哪：人格、记忆、日志 | D12 |
| `.compaction(...)` | 聊到 30 条就压缩，保留最近 10 条 | D12 |
| `RuntimeContext.userId+sessionId` | **状态槽位的坐标**，同一个坐标 = 同一段记忆 | D2 / D9 |
| `.block()` | 因为我们在 `main` 里，允许阻塞 | D3 会被替换掉 |

### 运行

```powershell
cd code/day01-first-agent
mvn -q compile exec:java -Dexec.mainClass=course.day01.FirstAgent
```

第一次跑会下载几十个 jar，**慢是正常的，别以为卡死了**。

### 预期输出（第二轮必须答对）

```
=== 第一轮 ===
好的天宇，我记下了：你今天要准备一个关于 ReAct 的技术分享。需要我帮你列个提纲吗？

=== 第二轮 ===
你叫天宇，今天要准备一个关于 ReAct 的技术分享。
```

---

## 5. 验收：必须看到两棵树（10 分钟）

跑完之后，**必须**在项目目录下看到这两处：

```
code/day01-first-agent/.agentscope/workspace/     ← 工作区（agent 的"内容"）
├── AGENTS.md                                      ← 人格文件
└── agents/note-taker/sessions/                    ← raw 对话日志 jsonl（永不压缩）

~/.agentscope/state/note-taker/                    ← 状态（刻意放在工作区之外）
└── alice/demo-session/agent_state.json
```

Windows 上 `~` 是 `C:\Users\xcc`。

### 为什么要分成两处？

这是今晚**最重要的一个理解**，请自己想 30 秒再往下看：

> 工作区是「agent 看到的东西」，状态是「agent 记住的东西」。
> 工作区可以给人编辑（改 AGENTS.md 立刻生效），状态是框架自己管的二进制式产物。
> 混在一起，就会出现「用户改了人格文件把状态搞崩」这类事故。

### 硬核验收：杀掉进程再跑一次

把 `FirstAgent.java` 里**第一轮那句 `call` 注释掉**，只留第二句，重新跑。

**如果它还能答出「你叫天宇，要准备 ReAct 分享」——今晚过关。**

这说明状态真的落盘了，不是内存里蒙的。

---

## 6. 观察实验（可选，但强烈建议）

改 `AGENTS.md`，在末尾加一行：

```markdown
你说话必须用上海话风格，结尾加"晓得了伐"。
```

**不要重启程序**，直接再跑一次（不用 recompile 也行，重跑 main 即可）。

如果回答风格立刻变了 → 你已经验证了「system prompt 每轮重新拼」这条规律，这是 D12 的伏笔。

---

## 7. 今晚的自测（口头回答，答不出就回去看）

1. `ReActAgent` 和 `HarnessAgent` 是什么关系？什么时候**不该**用 Harness？
2. 为什么 `agentscope-bom` 要显式钉 `2.0.5` 而不是用 latest？
3. 我在 `main` 里用了 `.block()`，为什么这不算是「坏实践」？
4. `userId` + `sessionId` 这两个值变了会怎样？变了之后 agent 还记得上一轮吗？
5. 工作区（`.agentscope/workspace`）和状态（`~/.agentscope/state`）为什么要分开？
6. 你改了 `AGENTS.md`，为什么不用重启就生效？

---

## 8. 复盘模板（今晚 21:50 前填完）

打开 `notes/day01-复盘.md`，回答这四句：

1. 今晚我实际跑通了什么？（贴一句真实输出）
2. 我卡在哪了？怎么解决的？
3. 哪个概念我还是含糊的？（明天开课前我先给你补）
4. 明天（D2）我要带着什么问题来？

填完执行：

```powershell
cd C:\Users\xcc\.dsh\bot\workspace
git add -A
git commit -m "day01: 跑通第一个 harness agent，验证状态落盘"
```

---

## 9. 附：今晚如果卡住，按这个顺序自查

| 症状 | 大概率原因 | 怎么办 |
| --- | --- | --- |
| `class file version 61` 报错 | JVM 不是 17+ | 查 `JAVA_HOME` |
| 解析不到 2.1.0-BETA1 之外的版本 | 没钉版本号 | 检查 pom 里 `${agentscope.version}` |
| `401 / invalid api key` | 环境变量没设或名字写错 | `echo $env:DASHSCOPE_API_KEY` |
| 第二轮记不住 | 两次 `call` 用了不同 `sessionId` | 对比 `RuntimeContext` 两处 |
| 找不到 `agent_state.json` | 状态存储路径在 `~` 下不是项目里 | `ls C:\Users\xcc\.agentscope\state` |
| `NoClassDefFoundError: reactor/...` | 只引了 core 没引 harness | 确认 harness 在依赖里 |
| `不再支持源选项 5` | Maven 3.6.3 默认 compiler 插件 3.1，不认 `<release>` | 钉 `maven-compiler-plugin` 3.11.0（我已写进 pom，见 `docs/踩坑记录.md`） |

---

> 明天 D2 预告：`RuntimeContext` vs `AgentState` —— 全书最重要的一张表。
> 今天你只是「用」了它，明天你要能讲清楚**为什么必须有这两个东西**。
