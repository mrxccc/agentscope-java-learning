# AgentScope-Java 21 天学习仓库

> 目标：三周内从「跑通第一个 agent」到「能独立上生产的多副本 agent 服务」。
> **双线并行**：AgentScope Java 2.0.5 + JDK 21 LTS，每天两样都落在同一份代码里。
> 每晚 21:00 开始，Bot 提醒 + 监督，当天必须产出代码 + 复盘。

## 仓库结构

```
.
├── AgentScope-Java-学习指南.md   ← 参考总纲（原始资料，只读）
├── course/                        ← 课件：21 天逐日讲义
│   ├── 00-总纲.md                 ← 排期表 + JDK 21 特性清单
│   └── dayNN.md
├── notes/                         ← 复盘
│   └── dayNN-复盘.md
├── progress/
│   └── 学习进度.md                ← 打卡表（我监督时看这张）
├── tools/
│   └── check-env.ps1              ← 环境自检 + 修正（JAVA_HOME / PATH / 编码）
├── docs/
│   └── 踩坑记录.md                ← 真实踩到的坑
└── code/
    └── dayNN-xxx/                 ← 一个模块一天，互不污染
```

## 每天固定流程（90 分钟）

1. **21:00** 我提醒开课，给当天 `course/dayNN.md`
2. **回顾 10 min** → **新知 20 min** → **AgentScope 动手 30 min** → **JDK 21 动手 20 min**
3. **自测**：课件末尾问题口头答一遍
4. **复盘**：填 `notes/dayNN-复盘.md`
5. **打卡**：`progress/学习进度.md` 打勾 + `git commit`

## 环境（已核查）

| 项 | 版本 | 说明 |
| --- | --- | --- |
| JDK | **21.0.4**（`C:\Program Files\Java\jdk-21`） | `JAVA_HOME` 设在 Machine 级；PATH 用 `%JAVA_HOME%\bin` 引用它 |
| Maven | 3.6.3 | 必须显式钉 `maven-compiler-plugin` 3.11.0 |
| git | 2.32.0 | 无要求 |

### 每开一个新窗口，先执行

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
. .\tools\check-env.ps1
```

**注意前面是 `. `（点 + 空格）**，这是 dot-source，否则环境变量改了会丢。

### 模型：默认 DeepSeek

课程所有代码默认 `deepseek:deepseek-chat`，需要一个 key：

```powershell
$env:DEEPSEEK_API_KEY = "sk-xxxx"
# 永久：重开窗口生效
[Environment]::SetEnvironmentVariable("DEEPSEEK_API_KEY", "sk-xxxx", "User")
```

换模型只设 `AGENTSCOPE_MODEL`，不改代码：

```powershell
$env:AGENTSCOPE_MODEL = "dashscope:qwen-plus"
```

⚠️ DeepSeek 没有独立 artifact，它在 `agentscope-extensions-model-openai` 包里（该包同时含 openai / deepseek / kimi / glm / minimax 五个 provider）。

### 环境：PATH 引用 JAVA_HOME

跟 Java 版本有关的是**两条互不相干的路径**：

| 命令 | 看哪个 | 说明 |
| --- | --- | --- |
| `mvn compile` / `mvn -v` | `JAVA_HOME` | Maven 启动脚本主动读 |
| `java` / `javac` | `PATH` | Windows 按顺序找 exe，**不读 JAVA_HOME** |

本仓库已把系统 PATH 里的 JDK 条目统一改成一条变量引用：

```
%JAVA_HOME%\bin
```

好处：**换 JDK 只改 `JAVA_HOME` 一处，PATH 一个字都不用动。**

```powershell
# 换 JDK 25
[Environment]::SetEnvironmentVariable('JAVA_HOME','C:\Program Files\Java\jdk-25','Machine')
# 重开窗口即可
```

> ⚠️ Windows 限制：Machine PATH 里的 `%VAR%` 只能展开 **Machine 级**变量。
> 所以 `JAVA_HOME` 必须设在 Machine 级，否则 `%JAVA_HOME%` 不展开，java 直接找不到。

**另外**：环境变量是**进程启动快照**。改系统设置后新开窗口才生效，旧窗口要跑 `check-env.ps1`。

### 修复历史（这台机器踩过的坑，值得一读）

修之前 `java` / `javac` / `mvn` 给出了三个不同答案：

```
java  -version  →  1.8.0_231      ← PATH 里 javapath 是 JRE 1.8
javac -version  →  找不到命令      ← PATH 里 jdk-17 那条少了 \bin
mvn   -v        →  Java 21.0.4    ← JAVA_HOME 是 21
```

两个坑：**PATH 里少写 `\bin` 等于没写**；**老 JDK 塞的 `javapath` 是 JRE 不是 JDK**。

修复脚本：`tools/fix-path-admin.ps1`（清理坏条目）、`tools/use-java-home.ps1`（改用变量引用）。

### 为什么不用 JDK 17

官方最低 17，但课程选 21，因为三个场景 17 写法很别扭：

- 多行 system prompt → 文本块
- 上下文载体 → `record`
- 阻塞式工具 → 虚拟线程

详细对照见 `course/00-总纲.md` 的「为什么用 JDK 21」表。

## 每天必须留下的三样东西

- 一个能跑的代码产物
- 一份 `notes/dayNN-复盘.md`
- 一次 commit（格式 `dayNN: 一句话产出`）
