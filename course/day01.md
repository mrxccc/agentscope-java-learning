# Day 1 · 环境、心智模型、跑通第一个 Agent

> 日期：2026-12-07（周一）　预计 90 分钟
> AgentScope 部分：§0 定位 + §1 环境与第一次跑通
> JDK 21 部分：record / 文本块 / 虚拟线程
> 目标：**今晚结束时，你亲手跑出一个能记住上一轮对话的 agent，并且代码里已经用上 JDK 21 的三样东西。**

---

## 0. 开课前 5 分钟：两个心智模型，一旧一新

### 0.1 AgentScope 只有三层（旧的认知要换掉）

| 层 | 类 | 一句话 |
| --- | --- | --- |
| 推理内核 | `ReActAgent` | 思考 → 调工具 → 观察 → 再思考 的循环 |
| 工程外壳 | `HarnessAgent` | 把工作区、记忆、压缩、子 agent、沙箱打包成 builder |
| 扩展 | `agentscope-extensions-*` | 模型厂商、存储、MCP、协议，用哪个引哪个 |

**今天你只碰 `HarnessAgent`**，它是官方 quickstart 入口，也是后面 20 天的主线。

### 0.2 JDK 21 在这门课里的定位

官方最低要求是 **JDK 17**。我们选 **JDK 21 LTS**，不是为了追新，是因为有三个地方 17 做起来很别扭、21 做起来很自然：

| 场景 | 17 的写法 | 21 的写法 |
| --- | --- | --- |
| system prompt 多行 | `"a\n" + "b\n" + "c"` | `"""a\nb\nc"""` 文本块 |
| 工具入参 / 业务上下文 | 一个 class + getter + equals + hashCode | `record Learner(String name, String goal) {}` |
| 工具里调 JDBC / HTTP（阻塞） | 调线程池大小，或者接受低吞吐 | `Thread.ofVirtual().start(...)` |

**今天这三样都要在你自己的代码里跑一次。**

### 0.3 ⚠️ 今天必须建立的防坑意识

网上大量中文教程写的是 **1.x**，下面这些在 2.0 里已经删了：

- `io.agentscope.core.pipeline.*`（Pipeline / MsgHub）→ 改用子 agent
- 扁平 Hook 体系 → 改成 **Middleware**（五个位置）
- 模型类从 core 拆到 `agentscope-extensions-model-*`

**规则：只认 `java.agentscope.io/v2/zh/`。看到 `pipeline`、`MsgHub`、`Hook` 字样的教程直接关掉。**

---

## 1. 环境：你的机器已经配好了（5 分钟）

我已经查过你的机器：

```
JDK 17.0.12  ← JAVA_HOME 现在指向这个
JDK 21.0.4   ← C:\Program Files\Java\jdk-21 已装好
Maven 3.6.3
git 2.32.0
```

**全局 `JAVA_HOME` 还是 17，我们不动它**（免得影响你其它老项目）。本课程用一个脚本在**当前窗口**切到 21：

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
. .\tools\use-jdk21.ps1
```

看到这个就对了：

```
JAVA_HOME = C:\Program Files\Java\jdk-21
java      = java version "21.0.4" 2024-07-16 LTS
maven     = Apache Maven 3.6.3 ...
```

### 这里有个必须理解的 PowerShell 坑

```powershell
.\tools\use-jdk21.ps1       # ❌ 错：在子作用域跑，退出后 JAVA_HOME 又变回 17
. .\tools\use-jdk21.ps1     # ✅ 对：dot-source，在当前作用域执行
```

差别就在前面那个**点号加空格**。这是 PowerShell 的作用域规则，和 Java 的 `static` 完全不是一回事。

### 为什么 pom 里加了 enforcer

`code/day01-first-agent/pom.xml` 里有一段：

```xml
<requireJavaVersion>
    <version>[21,)</version>
    <message>本课程要求 JDK 21+。先执行 tools/use-jdk21.ps1 再 build。</message>
</requireJavaVersion>
```

**这是故意的。** 如果你忘了切 21 就直接 `mvn compile`，它会立刻失败并告诉你原因，而不是等到运行时报一个莫名其妙的 `UnsupportedClassVersionError`。

> 工程习惯：**能在 build 期挂掉的错误，不要留到运行期。** 这条在 D6（权限）和 D17（多副本）会反复出现。

### 版本陷阱：BOM 里最新的是 BETA

我查了 Maven Central：

```
<latest>2.1.0-BETA1</latest>     ← 不要用
<version>2.0.5</version>          ← ✅ 用这个
```

pom 里已显式钉死 `2.0.5`。**永远不要让 Maven 帮你选「最新」。**

---

## 2. API Key（5 分钟）

`ModelRegistry` 用 `"<provider>:<model>"` 解析模型，并自动读环境变量：

| provider | 环境变量 |
| --- | --- |
| `dashscope` | `DASHSCOPE_API_KEY` |
| `deepseek` | `DEEPSEEK_API_KEY` |
| `openai` | `OPENAI_API_KEY` |
| `anthropic` | `ANTHROPIC_API_KEY` |
| `ollama` | `OLLAMA_BASE_URL`（本地无 key） |

三个选项，按你手上有什么选：

- 有 DashScope（阿里百炼）→ `dashscope:qwen-plus`，最稳
- 有 DeepSeek → `deepseek:deepseek-chat`，便宜
- 都没有 → 装 Ollama 跑 `ollama:qwen2.5:7b`，免费但慢

```powershell
# 当前窗口
$env:DASHSCOPE_API_KEY = "sk-xxxx"

# 永久（推荐）
[Environment]::SetEnvironmentVariable("DASHSCOPE_API_KEY", "sk-xxxx", "User")
```

换模型不用改代码，只要设环境变量 `AGENTSCOPE_MODEL`：

```powershell
$env:AGENTSCOPE_MODEL = "deepseek:deepseek-chat"
```

> 🔒 key 直接输你自己终端，别发给我。

---

## 3. AgentScope 侧：跑通第一个 Agent（30 分钟）

### 3.1 文件在哪

```
code/day01-first-agent/
├── pom.xml
└── src/main/java/course/day01/
    ├── FirstAgent.java        ← 纯 17 写法，用来对比
    └── FirstAgentJdk21.java   ← 21 写法，今天的主线
```

### 3.2 核心 20 行（`FirstAgentJdk21`）

```java
HarnessAgent agent = HarnessAgent.builder()
        .name("note-taker")
        .sysPrompt(SYS_PROMPT)                  // ← 文本块，见 4.1
        .model(model)
        .workspace(Path.of(".agentscope/workspace"))
        .compaction(CompactionConfig.builder()  // 聊到 30 条压缩，留 10 条
                .triggerMessages(30)
                .keepMessages(10)
                .build())
        .build();

RuntimeContext ctx = RuntimeContext.builder()
        .sessionId("jdk21-session")   // ← 会话槽位
        .userId("alice")              // ← 用户槽位
        .build();

agent.call(new UserMessage("我叫天宇，今天准备一个关于 ReAct 的技术分享。"), ctx).block();
agent.call(new UserMessage("我叫什么？我今天要干什么？"), ctx).block();
```

### 3.3 读这段代码要抓的四个点

| 位置 | 含义 | 哪天深入 |
| --- | --- | --- |
| `.workspace(...)` | agent 的「内容」放哪：人格、记忆、日志 | D12 |
| `.compaction(...)` | 上下文有界 | D12 |
| `userId + sessionId` | **状态槽位坐标**，同坐标 = 同记忆 | D2 / D9 |
| `.block()` | 在 `main` 里允许阻塞 | D3 会换成流式 |

### 3.4 运行

**先跑自检（不需要 API key）**，确认 JDK 21 环境没问题：

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
. .\tools\use-jdk21.ps1
cd code\day01-first-agent
mvn -q compile exec:java "-Dexec.mainClass=course.day01.FirstAgentJdk21" "-Dexec.args=--dry-run"
```

你会看到：

```
=== JDK 21 自检（不调模型）===
Java 版本 : 21.0.4

[1] 文本块 —— SYS_PROMPT 共 58 字符
    |你是一个帮助用户做笔记的助手。
    |回答简洁，不要客套话。
    |如果用户提供了姓名和目标，记住它们，之后被问到要能答出来。

[2] record —— Learner[name=自检同学, goal=验证 record]
    自动 equals: true
    ✅ 紧凑构造器拦住了空名字: name 不能为空

[3] 虚拟线程
    isVirtual=true

[4] switch 模式匹配（D3 会用）
    String     → 长字符串(4)
    ...
```

**然后跑真正的 agent**（需要 key）：

```powershell
mvn -q exec:java "-Dexec.mainClass=course.day01.FirstAgentJdk21"
```

第一次跑要下载几十个 jar，**慢是正常的**。

> 💡 **这个 `--dry-run` 是我给你留的退路**：万一今晚 key 没配好，你也能拿到今天的 JDK 21 分数，不至于整晚归零。工程上叫「可降级的验收标准」，D6 讲审批、D20 讲灰度都是同一个思路。

### 3.5 预期输出

```
使用模型: dashscope:qwen-plus
学习者: 天宇 → 准备一个关于 ReAct 的技术分享

=== 第一轮 ===
好的天宇，我记下了：你今天要准备一个关于 ReAct 的技术分享。

=== 第二轮（验证记忆落盘）===
你叫天宇，今天要准备一个关于 ReAct 的技术分享。

=== 虚拟线程演示：3 个独立会话并发 ===
[vt-阿宝] 阿宝你好，已记下你要学 Redis 缓存设计。
[vt-小美] 小美你好，已记下你要学 Spring Boot 自动配置。
[vt-老王] 老王你好，已记下你要学 JVM 调优。
```

---

## 4. JDK 21 侧：三样东西，都落在刚才那份代码里（30 分钟）

### 4.1 文本块（Text Block，JEP 378）

**17 写法**（`FirstAgent.java` 里）：

```java
.sysPrompt("你是一个帮助用户做笔记的助手。回答简洁。")
```

只有一个短句时看不出问题。真实项目里 system prompt 是这样：

```java
// ❌ 17 写法，改一行要找半天引号
String prompt = "你是一个帮助用户做笔记的助手。\n"
              + "回答简洁，不要客套话。\n"
              + "如果用户提供了姓名和目标，记住它们，之后被问到要能答出来。\n";
```

**21 写法**：

```java
private static final String SYS_PROMPT = """
        你是一个帮助用户做笔记的助手。
        回答简洁，不要客套话。
        如果用户提供了姓名和目标，记住它们，之后被问到要能答出来。
        """;
```

三条规则必须记住：

1. **开头的 `"""` 后面必须换行**，不能跟内容。
2. **结束的 `"""` 位置决定缩进基准**，所有行按「最左边那行」对齐裁掉缩进。
3. `\` 结尾表示「不换行」，`\s` 表示「保留这个空格」。

**验证一下第 2 条**：把结束的 `"""` 往左移两格，打印出来看看缩进变了没。这个实验你自己做，比看我写十遍有用。

### 4.2 record（JEP 395）

**17 写法**：

```java
public class Learner {
    private final String name;
    private final String goal;
    public Learner(String name, String goal) { this.name = name; this.goal = goal; }
    public String getName() { return name; }
    public String getGoal() { return goal; }
    // 还要写 equals / hashCode / toString，否则日志里看到的是 Learner@1a2b3c
}
```

**21 写法**：

```java
public record Learner(String name, String goal) {}
```

自动获得：`name()` `goal()` 访问器、`equals` `hashCode` `toString`、全参构造。

**为什么这门课重视 record？** 因为 AgentScope 的 `RuntimeContext.put(Class<T>, pojo)` 就是拿 **Class 当 key** 存业务对象：

```java
RuntimeContext ctx = RuntimeContext.builder()
        .userId("alice").sessionId("s1")
        .put(Learner.class, new Learner("天宇", "学 AgentScope"))  // ← record 当上下文载体
        .build();
```

D5 讲参数注入时，注入进 tool 的就是这种 record。**用普通 class 也能跑，但 record 让「这是不可变的数据」这件事在类型上就写清楚了。**

record 的三个限制（面试常问）：

- 字段全 `final`，**不能有可变状态** → 恰好适合做请求上下文
- 不能继承别的类（但可以实现接口）
- 可以写**紧凑构造器**做校验：

```java
public record Learner(String name, String goal) {
    public Learner {                       // 紧凑构造器：不用重复写赋值
        if (name == null || name.isBlank())
            throw new IllegalArgumentException("name 不能为空");
    }
}
```

#### ⚠️ 我写这份课件时踩的坑（你也会踩）

我第一版 `Learner` 是这么写的：

```java
public record Learner(String name, String goal) {}
```

然后在自检里写：

```java
try {
    new Learner("", "空名字应该被拒");
    System.out.println("❌ 紧凑构造器没生效");
} catch (IllegalArgumentException e) {
    System.out.println("✅ 拦住了: " + e.getMessage());
}
```

**运行结果：`❌ 紧凑构造器没生效`。**

因为我**根本没写紧凑构造器**——空 record 是「什么都不校验」的。我却以为它会自动校验。

**这个坑的教训**：`record` 只给你数据容器，**校验必须自己写**。想「靠类型系统保证合法」，record 做不到；要做到得靠 D5 会讲的「解析时构造，不解析就抛异常」的模式。

改完之后才变成 `✅ 紧凑构造器拦住了空名字`。你现在跑到的版本是修好的。

### 4.3 虚拟线程（Virtual Threads，JEP 444）

这是 JDK 21 最重要的东西，也是我们选 21 的**主要理由**。

**问题**：AgentScope 内核是响应式的（`Mono`/`Flux`），但你的工具几乎都是阻塞的——JDBC 查库、HTTP 调接口、读文件。阻塞在平台线程上，一个线程就卡住一个 OS 线程，几千并发直接爆。

**17 时代的解法**：`Schedulers.boundedElastic()`，调池大小、调队列、调拒绝策略。

**21 的解法**：

```java
Thread.ofVirtual().name("vt-" + name).start(() -> { /* 阻塞代码照写 */ });
```

虚拟线程由 JVM 调度到少量平台线程（carrier）上，**阻塞时会自动让出 carrier**。你不用再算池大小。

课件里的用法：

```java
List<Thread> threads = learners.stream()
        .map(l -> Thread.ofVirtual().name("vt-" + l.name()).unstarted(() -> {
            RuntimeContext c = RuntimeContext.builder()
                    .userId("u-" + l.name())
                    .sessionId("s-" + l.name())   // ← 每人独立会话
                    .build();
            String reply = agent.call(new UserMessage("..."), c).block();  // 这里在虚拟线程上阻塞，没事
            System.out.printf("[%s] %s%n", Thread.currentThread().getName(), reply);
        }))
        .toList();

threads.forEach(Thread::start);
threads.forEach(t -> { try { t.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } });
```

**四个必须知道的点：**

1. **虚拟线程不是「更快」，是「更省」**。单个任务不会变快，但一万个阻塞任务不会拖垮机器。
2. **`Thread.ofVirtual()` 创建的是守护线程**，主线程退出就全没了。所以要 `join()`。
3. **不要池化虚拟线程**。`Executors.newFixedThreadPool` 那种池化在虚拟线程上是反模式——每次 new 一个就行，成本极低。
4. **`synchronized` 会钉住 carrier**（JDK 21 的限制，JDK 24 才修）。所以在虚拟线程里优先用 `ReentrantLock`，别用 `synchronized`。这条现在记下，D7 会踩。

### 4.4 今天**不碰**的：`StructuredTaskScope`

它是 JDK 21 的**预览 API**（JEP 453）。我试过了，不加 `--enable-preview` 直接编译报：

```
java.util.concurrent.StructuredTaskScope 是预览 API，默认情况下处于禁用状态。
（请使用 --enable-preview 以启用预览 API）
```

而且 preview 编译出的 class **只能在同一 JDK 版本上跑**，跨版本直接 `UnsupportedClassVersionError`。

所以：**D13 讲子 agent 并发委派时，单独开一个模块演示它**，主线代码不用。

> 这条就是「知道什么不该用」——比会用更重要。

---

## 5. 验收：必须看到两棵树（10 分钟）

跑完后**必须**看到：

```
code/day01-first-agent/.agentscope/workspace/     ← 工作区（agent 的"内容"）
├── AGENTS.md                                      ← 人格文件
└── agents/note-taker/sessions/                    ← raw 对话日志 jsonl（永不压缩）

C:\Users\xcc\.agentscope\state\note-taker\         ← 状态（刻意在工作区之外）
└── alice/jdk21-session/agent_state.json
```

### 为什么必须分开？想 30 秒再看

> 工作区是「agent 看到的东西」，状态是「agent 记住的东西」。
> 工作区可以给人编辑（改 AGENTS.md 立刻生效），状态是框架自己管的产物。
> 混在一起，就会出现「用户改了人格文件把状态搞崩」的事故。

### 硬核验收（三道，全过才发 D2）

**① 状态真的落盘**

把 `FirstAgentJdk21.java` 里第一轮那句 `agent.call(...)` 注释掉，重跑。

还能答出「你叫天宇，要准备 ReAct 分享」→ 状态真的在磁盘上，不是内存里蒙的。

**② 文本块缩进实验**

把 `SYS_PROMPT` 结束的 `"""` 往左移两格，重跑，观察 system prompt 的缩进变了没。
（用 `.doOnNext(msg -> ...)` 看不到 prompt，可以改成打印 `SYS_PROMPT.length()` 看长度变化。）

**③ 虚拟线程真的跑了虚拟线程**

在虚拟线程体里加一行 `System.out.println(Thread.currentThread().isVirtual());`
输出 `true` → 确认是虚拟线程，不是平台线程。

---

## 6. 观察实验（选做，但强烈建议）

在 `AGENTS.md` 末尾加一行：

```markdown
你说话必须用上海话风格，结尾加"晓得了伐"。
```

**不要重启程序**，直接重跑。

风格立刻变了 → 你已经验证了「system prompt 每轮重新拼」，这是 D12 的伏笔。

---

## 7. 今晚自测（口头答，答不出回去看）

**AgentScope 侧**

1. `ReActAgent` 和 `HarnessAgent` 什么关系？什么时候**不该**用 Harness？
2. 为什么 BOM 要钉 `2.0.5` 而不是 latest？
3. `main` 里用 `.block()` 为什么不算坏实践？
4. 改 `userId` / `sessionId` 会怎样？还记得上一轮吗？
5. 工作区和状态为什么分开存？
6. 改 `AGENTS.md` 为什么不用重启？

**JDK 21 侧**

7. 文本块的**结束** `"""` 往左移，内容缩进会怎样？
8. `record` 自动生成哪三样东西？它「不能变」这个限制为什么正好适合做上下文？
9. 虚拟线程比平台线程「更快」吗？如果不是，它省的是什么？
10. 虚拟线程里为什么优先用 `ReentrantLock` 而不是 `synchronized`？
11. `StructuredTaskScope` 今天为什么不能用？不加 `--enable-preview` 会报什么错？

---

## 8. 复盘（21:50 前填完）

打开 `notes/day01-复盘.md`，填完四句 + 打分，然后：

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
git add -A
git commit -m "day01: 跑通 harness agent + record/文本块/虚拟线程"
```

---

## 9. 卡住了按这个表自查

| 症状 | 原因 | 怎么办 |
| --- | --- | --- |
| `不再支持源选项 5` | Maven 3.6.3 默认 compiler 3.1，不认 `<release>` | 已修好（钉 3.11.0），别改回去 |
| `ClassNotFoundException: StructuredTaskScope` | 用了预览 API | 今天不用它，D13 再说 |
| enforcer 报 `RequireJavaVersion` | 没切 JDK 21 | `. .\tools\use-jdk21.ps1`（注意点号） |
| `UnsupportedClassVersionError: 65` | 编译用 21、运行用 17 | 同一个窗口里切 21 再跑 |
| `401 / invalid api key` | 环境变量没设或名字错 | `echo $env:DASHSCOPE_API_KEY` |
| 第二轮记不住 | 两次 call 用了不同 sessionId | 对比两处 `RuntimeContext` |
| 中文乱码 | 控制台 GBK | `chcp 65001`，或 `$env:JAVA_TOOL_OPTIONS="-Dfile.encoding=UTF-8"` |
| 虚拟线程打印 `false` | 用了 `Thread.ofPlatform()` | 检查创建方式 |

---

> **明天 D2 预告**：`RuntimeContext` vs `AgentState` —— 全书最重要的一张表。
> 今天你只是「用」了它，明天要能讲清**为什么必须有这两个东西**。
> JDK 21 侧：`var` 类型推断 + record 做上下文载荷，以及「什么时候**不该**用 var」。
