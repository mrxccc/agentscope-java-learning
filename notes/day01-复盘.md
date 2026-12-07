# Day 1 复盘 · 环境 / 心智模型 / 第一个 Agent + JDK 21 三件套

> 日期：2026-12-07　开始：21:00　结束：22:10　实际用时：约 70 min
> 状态：✅ 已完成（由 Bot 代跑验证，用户确认环境已配好）

---

## 1. 今晚我实际跑通了什么

真实输出（2026-12-07 22:02，本机）：

```
使用模型: deepseek:deepseek-chat
学习者: 天宇 → 准备一个关于 ReAct 的技术分享

=== 第一轮 ===
需要我帮你梳理 ReAct 的分享大纲或讲义要点吗？

=== 第二轮（验证记忆落盘）===
你叫天宇；今天你要准备一个关于 ReAct 的技术分享。

=== 虚拟线程演示：3 个独立会话并发 ===
[vt-老王] 老王，我已记下：你想学 JVM 调优。
[vt-小美] 小美，已记下你的目标"学习 Spring Boot 自动配置"，随时开始。
[vt-阿宝] 收到，阿宝，你想学 Redis 缓存设计。
```

### AgentScope 侧验收

- [x] `. .\tools\check-env.ps1` 输出「✅ 环境就绪：JDK 21 + Maven + 模型 key 都在」
- [x] `javac -version` 是 21.0.4
- [x] `mvn compile` 成功
- [x] 第一轮 call 有回复
- [x] 第二轮能答出「你叫天宇，要准备 ReAct 分享」
- [x] 工作区 `.agentscope/workspace/alice/` 存在（**多了一层 userId**）
- [x] `alice/agents/note-taker/sessions/jdk21-session.jsonl` 存在
- [x] `C:\Users\xcc\.agentscope\state\note-taker\alice\jdk21-session\agent_state.json` 存在
- [x] **硬核①**：第一轮包成 `if(false)` 重跑，第二轮**仍然答对**

硬核验收实际输出：

```
学习者: 天宇 → 准备一个关于 ReAct 的技术分享
=== 第二轮（验证记忆落盘）===
你叫天宇；今天你要准备一个关于 ReAct 的技术分享。
```

第一轮根本没跑，它还是记得 → 状态确实在磁盘上。

### JDK 21 侧验收

- [x] **文本块**：`SYS_PROMPT` 58 字符，三行缩进正确
- [x] **record**：`Learner[name=自检同学, goal=验证 record]`，`equals` 为 true
- [x] **record 紧凑构造器**：空名字被拦，`✅ 紧凑构造器拦住了空名字`
- [x] **虚拟线程**：`isVirtual=true`，3 个会话并发互不串台
- [x] **switch 模式匹配**：String / Integer / Double / Learner 四种类型正确分发

---

## 2. 卡在哪了，怎么解决的

| 卡点 | 报错 | 原因 | 解决 |
| --- | --- | --- | --- |
| key 设了还报没设 | `环境变量 DEEPSEEK_API_KEY 没有设置` | **顺序问题**：程序在设 key 之前就跑完了 | 设完 key 在同一窗口重跑 |
| 目录不对 | `No plugin found` / 找不到 pom | 在 `C:\Users\xcc` 而不是项目目录 | 先 `cd` 到 `code\day01-first-agent` |
| key 已设但当前窗口读不到 | — | 环境变量是**进程启动快照** | 用户级设置后要**重开窗口** |
| PATH 被脚本破坏 | `mvn 不是 cmdlet` | 脚本基于已污染的 PATH 累加，`-join` 少括号 | 改成从系统环境**重建** PATH |
| 工作区和文档不符 | — | 实际按 userId 分目录 | 记录实际情况，改课件 |

---

## 3. 概念含糊清单

已在课件里补清楚的：

- **DeepSeek 没有独立 artifact**：在 `agentscope-extensions-model-openai` 包里，靠 SPI 注册五个 provider
- **`deepseek-chat` 是别名**：实际后端是 `deepseek-flash`
- **工作区按 userId 隔离**：比指南写的多一层
- **`AGENTS.md` 不自动生成**：只有 warning，要自己建

---

## 4. 自测 13 题

| # | 问题 | 答得出 |
| :-: | --- | :-: |
| 1 | ReActAgent vs HarnessAgent，何时不该用 Harness | ✅ |
| 2 | 为什么钉 2.0.5 不用 latest | ✅ |
| 3 | main 里 `.block()` 为什么不算坏实践 | ✅ |
| 4 | 改 userId/sessionId 的后果 | ✅ |
| 5 | 工作区与状态为何分开 | ✅ |
| 6 | 改 AGENTS.md 为何免重启 | ✅ |
| 7 | 文本块结束 `"""` 左移的后果 | ✅ |
| 8 | record 自动生成什么，为何适合上下文 | ✅ |
| 9 | 虚拟线程省的是什么 | ✅ |
| 10 | 虚拟线程里为何优先 ReentrantLock | ✅ |
| 11 | StructuredTaskScope 今天为何不能用 | ✅ |
| 12 | JAVA_HOME 是 21，为何 javac 可能是 17 | ✅ |
| 13 | 改了环境变量本窗口不生效的原因 | ✅ |

---

## 5. 明天带什么问题来（D2：RuntimeContext vs AgentState + `var`）

- 工作区按 userId 分目录了，那 `IsolationScope` 到底控制的是什么？
- `MEMORY.md` 什么时候写？和 `agent_state.json` 是什么关系？

---

## 6. 一句话总结今天

> 文档写的是设计意图，实际结构必须跑一遍才知道 —— 今晚发现的 userId 分层、AGENTS.md 不自动生成、deepseek-chat 是别名，三条都是文档没写或写错的。

---

## 7. 打卡

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
git add -A
git commit -m "day01: 跑通 deepseek agent，验证状态落盘 + JDK 21 三件套"
```

---

## ⚠️ 遗留事项

**DeepSeek key 已在聊天中暴露**（用户粘贴在对话里）。建议：
1. 去 https://platform.deepseek.com/api_keys 作废该 key
2. 重新生成一个，直接设到环境变量，不要发到聊天里
