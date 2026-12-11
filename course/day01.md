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

## 1. 环境：两套机制，怎么收成一套（8 分钟）

先说结论，你现在机器上的真实状态：

```
JAVA_HOME = C:\Program Files\Java\jdk-21
PATH      = %JAVA_HOME%\bin;...        ← 注意这里用了变量引用
java      = 21.0.4
javac     = 21.0.4
mvn       = 21.0.4
```

**四处一致，都是 21。** 但这不是天然就这样的 —— 你这台机器之前是坏的，而且坏得很典型。

### 1.1 先理解「两套机制」

Windows 上跟 Java 版本有关的，是**两条互不相干的路径**：

| 你敲的命令 | 它看哪个 | 为什么 |
| --- | --- | --- |
| `mvn compile` / `mvn -v` | **`JAVA_HOME`** | Maven 启动脚本主动读这个变量 |
| `java` / `javac` | **`PATH`** 里第一个命中的 exe | Windows 只按 PATH 顺序找文件 |

**Windows 从不读 `JAVA_HOME` 去解析命令。** 只有 Maven / Gradle / Tomcat 这类工具自己读。

所以「我改了 `JAVA_HOME`，为什么 `java` 还是老的？」—— 因为 `java` 根本不看它。

### 1.2 你机器当时到底坏在哪（真实案例）

修之前查出来的状态，是个很典型的组合故障：

```
JAVA_HOME = C:\Program Files\Java\jdk-21        ← 已经是 21（Maven 走这个，所以 mvn 正常）
PATH 里第 1 条：C:\Program Files\Java\jdk-17     ← ⚠️ 少了 \bin！
PATH 里还有：...\Oracle\Java\javapath            ← ⚠️ 这个目录里是 JRE 1.8
```

于是出现了三个互相矛盾的版本：

```
java  -version  →  1.8.0_231     ← 被 javapath 抢到（PATH 里 jdk-17 那条没有 \bin，命中不了）
javac -version  →  找不到命令     ← 因为 jdk-17 那条少了 \bin，javac 根本没进 PATH
mvn   -v        →  Java 21.0.4   ← JAVA_HOME 是 21，Maven 用它
```

**这就是「我以为我在 21 上」的典型陷阱。** 三个命令，三个答案。

> 记住这两个坑：
> - PATH 里写的是**目录**，少写了 `\bin` 就等于没写
> - 老 JDK 安装会塞一个 `javapath` 目录进 PATH，里面是 JRE 不是 JDK，且版本很旧

### 1.3 怎么修：让 PATH 引用 JAVA_HOME

最直接的修法是往 PATH 里再写一条 `C:\Program Files\Java\jdk-21\bin`。但那样有个后患：

```
改 JDK 版本时要改两处 → 总有一天会漏一处
```

**更好的做法是让 PATH 引用变量：**

```
PATH 里写  %JAVA_HOME%\bin
而不是写   C:\Program Files\Java\jdk-21\bin
```

这样 `JAVA_HOME` 成了**唯一的事实来源**：

```
以后换 JDK 25：
  [Environment]::SetEnvironmentVariable('JAVA_HOME','C:\...\jdk-25','Machine')
  重开窗口 ← 完事，PATH 一个字都不用动
```

> ⚠️ **Windows 的关键限制**：Machine 级 PATH 里的 `%VAR%` **只能展开 Machine 级变量**。
> 如果你的 `JAVA_HOME` 只在 User 级设置，`%JAVA_HOME%` 在 Machine PATH 里会原样保留、不展开，Java 直接找不到。
> 所以本课程要求 `JAVA_HOME` 必须设在 **Machine 级**。

### 1.4 每开窗口先跑这个

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
. .\tools\check-env.ps1
```

它做两件事：**验证**四处是否一致，以及在你拿到的是旧窗口时**自动修正**。

看到这个就对了：

```
【JDK】
  JAVA_HOME = C:\Program Files\Java\jdk-21
  java      = C:\Program Files\Java\jdk-21\bin\java.exe
  javac     = C:\Program Files\Java\jdk-21\bin\javac.exe
  javac 版本 = javac 21.0.4
  maven 用之 = Java version: 21.0.4, ...

【模型 key】
  ✅ DEEPSEEK_API_KEY 已设置

✅ 环境就绪，可以开始。
```

### 1.5 有个必须理解的 PowerShell 坑

```powershell
.\tools\check-env.ps1       # ❌ 错：在子作用域跑，退出后环境变量全丢
. .\tools\check-env.ps1     # ✅ 对：dot-source，在当前作用域执行
```

差别就在前面那个**点号加空格**。这是 PowerShell 的作用域规则，和 Java 的 `static` 完全不是一回事。

**判断方法**：跑完立刻 `javac -version`。如果还是老版本，说明你漏了点号。

### 1.6 还有个坑：环境变量是进程快照

改系统环境变量之后：

- **新开的窗口** → 拿到新值
- **改之前就开着的窗口** → 还是旧值，必须重开

> 「我改了但没生效」的问题，90% 是这个原因。

`check-env.ps1` 会处理这种情况 —— 它从注册表重建 PATH 并**手动展开 `%JAVA_HOME%`**（因为 PowerShell 直接赋值不会展开变量引用），所以你哪怕在老窗口里跑，也能修好。

### 1.7 顺手记一个脚本设计原则

我第一版 `check-env.ps1` 是**在现有 PATH 上追加**。结果反复执行后 PATH 变成了：

```
C:\...\jdk-21\bin;C:\...\maven\binC:\Windows\System32C:\...\maven\bin...
```

**缺分号、重复三遍**，`mvn` 直接找不到。

修法：**每次从系统环境重建，不在自己的输出上累加。**

> 工程原则：**脚本必须幂等** —— 跑一次和跑十次结果一样。这条在 D17（状态存储）、D20（滚动重启）会再出现。

### 为什么 pom 里加了 enforcer

`code/day01-first-agent/pom.xml` 里有一段：

```xml
<requireJavaVersion>
    <version>[21,)</version>
    <message>本课程要求 JDK 21+。先执行 tools/check-env.ps1 再 build。</message>
</requireJavaVersion>
```

**这是故意的。** 它检查的是 **Maven 正在用的那个 JDK**（也就是 `JAVA_HOME`）。

因为 `JAVA_HOME` 现在是 21，所以正常情况下你**不会再看到这个报错**。但如果你哪天在某个 IDE 里配错了 JDK，或者环境变量被人改回去，它会在 build 期立刻拦住你：

```
[ERROR] Failed to enforce rule requireJavaVersion: 本课程要求 JDK 21+...
```

而不是让你跑到一半看到莫名其妙的 `UnsupportedClassVersionError`。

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

**本课程默认用 DeepSeek**：`deepseek:deepseek-chat`。代码里已经写死这个默认值，你只要配一个 key。

`ModelRegistry` 用 `"<provider>:<model>"` 解析模型，并自动读环境变量：

| provider | 环境变量 | 说明 |
| --- | --- | --- |
| **`deepseek`** | **`DEEPSEEK_API_KEY`** | **本课程默认** |
| `openai` | `OPENAI_API_KEY` | |
| `glm` | `ZHIPUAI_API_KEY` | |
| `kimi` | `MOONSHOT_API_KEY` | |
| `dashscope` | `DASHSCOPE_API_KEY` | |
| `anthropic` | `ANTHROPIC_API_KEY` | |
| `ollama` | `OLLAMA_BASE_URL`（本地无 key） | |

### ⚠️ 一个真实的坑：DeepSeek 没有单独的 artifact

我去 Maven Central 查过：

```
agentscope-extensions-model-deepseek  →  不存在
agentscope-extensions-model-openai    →  ✅ 2.0.5
```

打开 openai 那个 jar 才看到，里面装了**五个** provider：

```
META-INF/services/io.agentscope.core.model.spi.ModelProvider
  io.agentscope.extensions.model.openai.OpenAIModelProvider
  io.agentscope.extensions.model.openai.compat.deepseek.DeepSeekModelProvider   ← 在这里
  io.agentscope.extensions.model.openai.compat.kimi.KimiModelProvider
  io.agentscope.extensions.model.openai.compat.glm.GLMModelProvider
  io.agentscope.extensions.model.openai.compat.minimax.MiniMaxModelProvider
```

因为 DeepSeek / Kimi / GLM / MiniMax 都兼容 OpenAI 协议，所以做成一个包里的 compat 实现。

**所以 pom 引的是 `agentscope-extensions-model-openai`**，不是 `-deepseek`。引错会报 `Failed to create model for id: deepseek:...`（找不到 provider），而不是报 key 错——这个区别很重要，排查时别往 key 上找。

### 配 key

```powershell
# 当前窗口
$env:DEEPSEEK_API_KEY = "sk-xxxx"

# 永久（推荐，别每次重设）
[Environment]::SetEnvironmentVariable("DEEPSEEK_API_KEY", "sk-xxxx", "User")
```

> 永久设置后要**重开窗口**才生效（环境变量是进程启动快照）。老窗口跑 `. .\tools\check-env.ps1` 也不会补这个变量。

### 想换模型

不用改代码，设环境变量就行：

```powershell
$env:AGENTSCOPE_MODEL = "dashscope:qwen-plus"   # 换阿里的
$env:AGENTSCOPE_MODEL = "kimi:moonshot-v1-8k"   # 换月之暗面
```

但换了 provider 得同时有对应的 key 和对应的 jar（比如换 dashscope 就要在 pom 里加 dashscope 依赖）。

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
. .\tools\check-env.ps1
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
使用模型: deepseek:deepseek-chat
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
2. **缩进由「结束 `"""` 的位置」和「内容行的公共缩进」共同决定**，精确规则是：
   ```
   裁掉的缩进 = min(结束 """ 的缩进, 所有非空内容行的公共缩进)
   ```
3. `\` 结尾表示「不换行」，`\s` 表示「保留这个空格」。

#### ⚠️ 第 2 条我实测过了，和很多教程说的不一样

网上（包括我第一版课件）常说「按最左边那行对齐裁掉缩进」。**这个说法不准确。** 我写了个小程序实测三种情况：

```java
// A：结束 """ 和内容对齐（都缩进 16 格）
String a = """
        第一行
        第二行
        """;

// B：结束 """ 往左移 2 格（缩进 14）
String b = """
        第一行
        第二行
      """;

// C：结束 """ 往右移（缩进 20）
String c = """
        第一行
        第二行
            """;
```

**实测输出：**

```
[A] length=8    |第一行|
                |第二行|

[B] length=12   |  第一行|     ← 多了 2 个前导空格
                |  第二行|

[C] length=8    |第一行|       ← 和 A 完全一样
                |第二行|
```

**结论（这才是准确规则）：**

| 你把结束 `"""` 怎么移 | 结果 |
| --- | --- |
| 往**左**移 | 裁得少 → **保留更多缩进**（B 多了 2 空格） |
| 往**右**移 | 但内容行的公共缩进是下限 → **不会有变化**（C 和 A 一样） |

**为什么 C 不变**：裁掉的量是 `min(结束符缩进, 内容公共缩进)`。C 的结束符缩进是 20，内容公共缩进是 16，`min(20,16)=16` —— 还是裁 16 格。

**只有往左移才会改变结果**，因为那会让 `min` 取到结束符的缩进。

> 💡 这个实验值得你自己跑一遍。**「教程说的」和「实际跑的」不一致时，永远信实际跑的。** 这也是整个 D2 的主题。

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

1. **虚拟线程不是让「单个任务」变快，而是抬高「并发上限」**。单个任务耗时不变，但 500 个阻塞任务用虚拟线程能真并发（全都在等），用固定 200 的平台线程池就只能分 3 轮跑。
   实测对比见 D4：500 任务 × 100ms 阻塞 → 平台线程池 340ms，虚拟线程 132ms。
   所以既省内存，也常能缩短总耗时 —— 但缩短总耗时的原因是「并发度上去了」，不是「单个任务变快了」。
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

跑完后**必须**看到（这是这台机器上**实际**跑出来的结构，比课件原先写的多一层）：

```
code/day01-first-agent/.agentscope/workspace/       ← 工作区（agent 的"内容"）
└── alice/                                          ← ⚠️ 按 userId 分目录
    ├── MEMORY.md                                   ← 长期记忆（自动提炼）
    ├── memory/2026-12-07.md                        ← 事实流水账
    ├── agents/note-taker/sessions/
    │   ├── jdk21-session.jsonl                     ← raw 对话日志（永不压缩）
    │   └── jdk21-session.log.jsonl
    └── default/note-taker/jdk21-session/events/
        ├── 0-4-133143bf.jsonl                      ← 事件流分段
        └── 5-6-94d2d807.jsonl

C:\Users\xcc\.agentscope\state\note-taker\          ← 状态（刻意在工作区之外）
├── alice/jdk21-session/agent_state.json            ← ✅ 这个才是关键
└── dS3.../cy3.../agent_state.json                  ← 虚拟线程那三个会话
```

### ⚠️ 这里有个和官方文档不一致的地方，值得记住

课件原先（照着指南写的）说工作区是：

```
workspace/
├── AGENTS.md
└── agents/note-taker/sessions/
```

**实际跑出来不是这样。** 真实结构是：

```
workspace/
└── alice/                      ← 多了一层 userId
    ├── MEMORY.md
    ├── memory/
    └── agents/note-taker/sessions/
```

**为什么**：多租户隔离。工作区是**按 userId 分目录**的，这样 alice 和 bob 的文件天然不互相踩。你上面看到 `u-小美/`、`u-老王/` 就是虚拟线程那三个用户各自的工作区。

`AGENTS.md` 也确实没自动生成 —— 需要你自己建（框架给的是 warning：`Workspace directory does not exist ... Please create it and add AGENTS.md`）。

> **教训**：文档写的是「设计意图」，实际跑出来才算数。**「跑一遍看真实结构」这件事，比读十遍文档有用。**
> 这也是我今天陪你学的方式：不是我讲你听，而是我先把坑踩一遍，再告诉你哪里有坑。

### 为什么状态要和工作区分开？想 30 秒再看

> 工作区是「agent 看到的东西」，状态是「agent 记住的东西」。
> 工作区可以给人编辑（改 AGENTS.md 立刻生效），状态是框架自己管的产物。
> 混在一起，就会出现「用户改了人格文件把状态搞崩」的事故。

### 硬核验收（三道，全过才发 D2）

**① 状态真的落盘** —— 今天已经帮你验过了

把 `FirstAgentJdk21.java` 里第一轮那句 `agent.call(...)` 包成 `if(false)`，重跑。

**实测结果**（2026-12-07 22:03 在这台机器上跑出来的）：

```
学习者: 天宇 → 准备一个关于 ReAct 的技术分享
=== 第二轮（验证记忆落盘）===
你叫天宇；今天你要准备一个关于 ReAct 的技术分享。   ← 第一轮根本没跑，它还是记得
```

**这就是状态真的在磁盘上的铁证。** 不是内存里蒙的，是 `agent_state.json` 里存着。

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

7. 文本块的**结束** `"""` 往左移，内容缩进会怎样？往**右**移呢？为什么两者不一样？
8. `record` 自动生成哪三样东西？它「不能变」这个限制为什么正好适合做上下文？
9. 虚拟线程比平台线程「更快」吗？如果不是，它省的是什么？
10. 虚拟线程里为什么优先用 `ReentrantLock` 而不是 `synchronized`？
11. `StructuredTaskScope` 今天为什么不能用？不加 `--enable-preview` 会报什么错？

**环境侧（今天最值钱的三题）**

12. `JAVA_HOME` 是 21，为什么 `java -version` 可能还是 1.8？两个变量分别管什么？
13. PATH 里写 `C:\Program Files\Java\jdk-17` 和写 `C:\Program Files\Java\jdk-17\bin`，差别是什么？
14. 为什么 PATH 里写 `%JAVA_HOME%\bin` 比写死完整路径好？它有什么限制？

---

## 7.5 自测答案（先自己答，答完再对）

> ⚠️ 别先看答案。先口头答一遍，再对照。**答错的地方才是你真正的收获。**

### AgentScope 侧

**1. `ReActAgent` 和 `HarnessAgent` 什么关系？什么时候不该用 Harness？**

**不是继承，是组合。** 反编译 `HarnessAgent` 能看到：

```java
private final io.agentscope.core.ReActAgent delegate;
public io.agentscope.core.ReActAgent getDelegate();   // 主动暴露出来
```

`HarnessAgent` 实现 `Agent` 接口，内部把调用转给 `delegate`，外面再包一层工作区、记忆、压缩、沙箱、子 agent。

```
HarnessAgent = ReActAgent + 工程层配置
```

**不该用 Harness 的时候**：只要「一问一答 + 调工具」，不需要跨会话记忆、不需要工作区文件、不需要子 agent。

代价是具体的：多一份磁盘状态、system prompt 多几百 token、多几个可能失败的点。

---

**2. 为什么 BOM 要钉 `2.0.5` 而不是 latest？**

因为 Maven Central 上 `latest` 和 `release` 都是 **`2.1.0-BETA1`**：

```xml
<latest>2.1.0-BETA1</latest>
<release>2.1.0-BETA1</release>
```

BETA 的 API 会变、bug 没收敛。不钉死的话，某天 `mvn clean compile` 会突然拉进一个 beta，然后编译失败 —— 而且你根本没改代码。

> 通用原则：**构建必须可重现。** 版本号要么钉死，要么用 lock 文件。

---

**3. `main` 里用 `.block()` 为什么不算坏实践？**

`block()` 的危害是「**占用线程**」。而 `main` 线程本来就是阻塞的，整个进程只跑这一次，阻塞它没有任何代价。

**进程边界阻塞是合理的** —— CLI 工具、批处理脚本、单元测试都该这么写。

真正的坏实践是在 **WebFlux 的 event loop** 上 `block()`：那会卡住 reactor 的线程池，几个人并发就能把服务打死。D11 会踩这个坑。

---

**4. 改 `userId` / `sessionId` 会怎样？还记得上一轮吗？**

**完全记不住。** 等同于换了个人、换了一段对话。

因为状态用 `(agentId, userId, sessionId)` **三元组**寻址（D2 会讲透）。D1 那次演练里，三个虚拟线程的用户 `u-阿宝` / `u-小美` / `u-老王` 各自落在不同目录，互不可见：

```
.agentscope/workspace/
├── alice/
├── u-阿宝/
├── u-小美/
└── u-老王/
```

---

**5. 工作区和状态为什么分开存？**

| | 工作区 | 状态 |
| --- | --- | --- |
| 是什么 | agent 看到的「内容」：人格、记忆笔记、日志 | agent 记住的「运行态」：对话历史、权限、迭代计数 |
| 谁改 | **人也可以改**（改 AGENTS.md 立刻生效） | **只有框架改** |
| 位置 | `.agentscope/workspace/` | `~/.agentscope/state/` |
| 格式 | Markdown / jsonl（可读、可编辑） | JSON（框架自己管） |

**混在一起的后果**：用户手改人格文件，顺手把框架状态搞坏，然后出现一个无法复现的诡异 bug。

> 判断标准：**这个东西人要不要编辑？** 要 → 工作区；不要 → 状态。

---

**6. 改 `AGENTS.md` 为什么不用重启？**

因为 **system prompt 每轮重新拼**。

`AGENTS.md` 不是启动时读一次缓存起来的，而是每次 `call` 前重新读文件、拼进 prompt。所以下一轮立刻生效。

这也解释了为什么 D1 里你改完 AGENTS.md 加「上海话风格」，重跑就变了 —— 中间没有重启。

---

### JDK 21 侧

**7. 文本块结束 `"""` 往左移，内容缩进会怎样？往右移呢？**

**往左移 → 缩进变多（保留）；往右移 → 没变化。**

这条我实测过，精确规则是：

```
裁掉的缩进 = min(结束 """ 的缩进, 所有非空内容行的公共缩进)
```

实测三种情况（内容行都是 16 格缩进）：

| 结束符缩进 | 计算 | 结果 |
| --- | --- | --- |
| 16（对齐） | `min(16,16)=16` | 裁 16 格，无前导空格，length=8 |
| **14（往左移）** | `min(14,16)=14` | 只裁 14 格 → **剩 2 个前导空格**，length=12 |
| 20（往右移） | `min(20,16)=16` | 还是裁 16 格 → **和第一种一样** |

**为什么往右移不变**：内容行的公共缩进（16）是下限，结束符再往右也裁不掉更多。

> 很多教程说「按最左边那行对齐裁掉」，**不准确**。只有往左移才会改变结果。

---

**8. `record` 自动生成哪三样？为什么「不能变」正好适合做上下文？**

三样：

1. **访问器方法** —— `name()` / `goal()`（注意：**不是** `getName()`）
2. **`equals` + `hashCode`** —— 按字段值比较
3. **`toString`** —— `Learner[name=天宇, goal=...]`，不是 `Learner@1a2b3c`

**为什么适合做上下文**：请求上下文从创建到结束**不该被修改**。如果它是可变的，某个中间件偷偷改了 `tenantId`，后面所有 tool 都会拿到错的租户，而且很难查。

`record` 用 `final` 字段从类型上就杜绝了这件事 —— 不是靠自觉，是编译器保证。

> ⚠️ **但 record 不做任何校验。** 我第一版写成空 record，以为它会自动拦空值，结果 `new Learner("")` 直接通过。必须自己写紧凑构造器：
> ```java
> public record Learner(String name) {
>     public Learner {                    // 紧凑构造器：不写参数、不写赋值
>         if (name == null || name.isBlank()) throw new IllegalArgumentException("name 不能为空");
>     }
> }
> ```

---

**9. 虚拟线程比平台线程「更快」吗？**

**不更快，是更省。**

单个任务的耗时不会变（甚至因为调度略慢一点点）。

它省的是**线程资源**：虚拟线程阻塞时自动让出 carrier 线程。所以 1 万个阻塞任务只需要几十个 OS 线程。

对比：

```
平台线程：1 万个阻塞调用 → 1 万个 OS 线程 → 内存 + 上下文切换爆炸
虚拟线程：1 万个阻塞调用 → 几十个 carrier → 平稳
```

> 一句话：**吞吐上去了，延迟没变。**

---

**10. 虚拟线程里为什么优先用 `ReentrantLock` 而不是 `synchronized`？**

因为 **JDK 21 里 `synchronized` 会「钉住」carrier 线程**（pinning）。

虚拟线程在 `synchronized` 块里阻塞时，它底下的 carrier 被占住，无法给别的虚拟线程用 —— 虚拟线程的优势直接消失。

**这个限制在 JDK 24 才修**（JEP 491）。所以 21 上要在虚拟线程里做锁，用 `ReentrantLock`（基于 `LockSupport`，知道怎么让出）。

> 排查技巧：`-Djdk.tracePinnedThreads=full` 能看到哪里发生了 pinning。

---

**11. `StructuredTaskScope` 今天为什么不能用？会报什么错？**

它在 **JDK 21 还是预览 API**（JEP 453，JDK 25 才正式）。

不加 `--enable-preview` 直接编译，我实测的原文报错：

```
java.util.concurrent.StructuredTaskScope 是预览 API，默认情况下处于禁用状态。
（请使用 --enable-preview 以启用预览 API）
```

**为什么不用 `--enable-preview`**：preview 编译出的 class **只能在同一 JDK 版本上跑**，跨版本直接 `UnsupportedClassVersionError`。等于把代码和 JDK 版本焊死。

所以课程主线不用它，D13 单独开模块演示。

> 「知道什么不该用」比「会用」重要。

---

### 环境侧

**12. `JAVA_HOME` 是 21，为什么 `java -version` 可能还是 1.8？**

**两套互不相干的机制：**

| 命令 | 看哪个 | 谁在读 |
| --- | --- | --- |
| `mvn` | **`JAVA_HOME`** | Maven 启动脚本主动读 |
| `java` / `javac` | **`PATH`** | Windows 按顺序找 exe，**从不读 JAVA_HOME** |

你这台机器当时的真实故障：PATH 里有个 `javapath` 目录，里面是 **JRE 1.8**，排在前面，所以 `java` 命中的是 1.8。

而 `JAVA_HOME` 是 21，所以 `mvn` 用的是 21 —— 于是三个命令给出三个答案。

> **Windows 从不读 `JAVA_HOME` 去解析命令。** 只有 Maven / Gradle / Tomcat 这类工具自己读。

---

**13. PATH 里写 `...\jdk-17` 和写 `...\jdk-17\bin`，差别是什么？**

PATH 里放的是**目录**，系统在这些目录里找 exe。

- `...\jdk-17` → 这个目录下**没有** `java.exe`（在 `bin` 子目录里）→ **找不到命令**
- `...\jdk-17\bin` → 正确

**这个错最隐蔽的地方**：它不报「路径错」，只报「找不到命令」，容易误判成「JDK 没装」。

你这台机器就是踩了这个坑 —— `javac` 完全不可用，但 JDK 明明装着。

---

**14. 为什么 `%JAVA_HOME%\bin` 比写死完整路径好？有什么限制？**

**好处是单一事实来源：**

```powershell
# 换 JDK 25，只改这一行
[Environment]::SetEnvironmentVariable('JAVA_HOME','C:\Program Files\Java\jdk-25','Machine')
# 重开窗口即可，PATH 一个字不动
```

写死的话，换版本要改 `JAVA_HOME` + `PATH` 两处 —— **总有一天会漏一处**，然后出现 D1 那种「三个命令三个版本」的故障。

**两个限制，都很坑：**

**限制 1：Machine PATH 里的 `%VAR%` 只能展开 Machine 级变量。**

如果 `JAVA_HOME` 只设在 User 级，`%JAVA_HOME%` 在 Machine PATH 里**原样保留、不展开**，java 直接找不到。

**限制 2：PATH 的值类型必须是 `REG_EXPAND_SZ`（可扩展字符串）。**

`REG_SZ`（普通字符串）不展开变量。而 `[Environment]::SetEnvironmentVariable('PATH', ...)` 写进去的**永远是 `REG_SZ`**。

这就是我昨晚踩的坑：用 PowerShell 改了 PATH，`%JAVA_HOME%` 不展开，`java` 彻底失联。

**正确写法必须绕过 .NET API：**

```powershell
$rk = [Microsoft.Win32.Registry]::LocalMachine.OpenSubKey(
    'SYSTEM\CurrentControlSet\Control\Session Manager\Environment', $true)
$rk.SetValue('Path', $newPath, [Microsoft.Win32.RegistryValueKind]::ExpandString)   # ← 关键
$rk.Close()
```

**查类型的方法：**

```powershell
(Get-Item 'HKLM:\SYSTEM\CurrentControlSet\Control\Session Manager\Environment').GetValueKind('Path')
# 要看到 ExpandString，不是 String
```

---

### 14 题里最值钱的三个

如果时间有限，只记住这三条：

| # | 结论 | 为什么值钱 |
| --- | --- | --- |
| 5 | 工作区 vs 状态的判断标准是「**人要不要编辑**」 | 这个标准能套用到后面所有分层决策 |
| 9 | 虚拟线程抬高**并发上限**（单个任务不变快） | 避免错误的技术选型 |
| 13 | **PATH 少写 `\bin` 等于没写** | 真实踩过，排查很费时间 |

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
| enforcer 报 `RequireJavaVersion` | Maven 用的 JDK 不是 21（看 `JAVA_HOME`） | `. .\tools\check-env.ps1` |
| `javac -version` 报「找不到命令」 | PATH 里那条 JDK 目录少了 `\bin` | 现在 PATH 是 `%JAVA_HOME%\bin`，不会再有这问题；老窗口跑 `check-env.ps1` |
| `java -version` 是 1.8，但 `mvn -v` 是 21 | PATH 里 `javapath` 被 JRE 1.8 占用 | 已从 PATH 删除；老窗口跑 `check-env.ps1` |
| 三个命令三个版本 | 两套机制（PATH 管裸命令，JAVA_HOME 管 Maven）+ 坏条目 | `. .\tools\check-env.ps1` |
| `UnsupportedClassVersionError: 65` | 编译用 21、运行用 17 | 同一个窗口里跑 `check-env.ps1` 再试 |
| `401 / invalid api key` | 环境变量没设或名字错 | `echo $env:DEEPSEEK_API_KEY` |
| `Failed to create model for id: deepseek:...` | 引错了 artifact（DeepSeek 在 openai 包里） | pom 引 `agentscope-extensions-model-openai` |
| 第二轮记不住 | 两次 call 用了不同 sessionId | 对比两处 `RuntimeContext` |
| 中文乱码 | 控制台 GBK | `. .\tools\check-env.ps1`（内含 `chcp 65001`） |
| 虚拟线程打印 `false` | 用了 `Thread.ofPlatform()` | 检查创建方式 |
| 改了系统 `JAVA_HOME` 但没生效 | 环境变量是进程启动快照 | 开新窗口，或在本窗口跑 `check-env.ps1` |

---

> **明天 D2 预告**：`RuntimeContext` vs `AgentState` —— 全书最重要的一张表。
> 今天你只是「用」了它，明天要能讲清**为什么必须有这两个东西**。
> JDK 21 侧：`var` 类型推断 + record 做上下文载荷，以及「什么时候**不该**用 var」。
