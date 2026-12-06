# Day 1 复盘 · 环境 / 心智模型 / 第一个 Agent + JDK 21 三件套

> 日期：2026-12-07　开始：21:00　结束：____　实际用时：____ min
> 状态：⬜ 未开始　⬜ 进行中　✅ 已完成

---

## 1. 今晚我实际跑通了什么

（贴真实输出，不要编）

```

```

### AgentScope 侧验收

- [ ] `. .\tools\check-env.ps1` 输出「✅ 三处都是 JDK 21」
- [ ] `javac -version` 是 21.0.4（不是 17）
- [ ] `mvn compile` 成功（enforcer 没拦）
- [ ] 第一轮 call 有回复
- [ ] 第二轮能答出「你叫天宇，要准备 ReAct 分享」
- [ ] `.agentscope/workspace/` 存在
- [ ] `.agentscope/workspace/agents/note-taker/sessions/*.jsonl` 存在
- [ ] `C:\Users\xcc\.agentscope\state\note-taker\alice\jdk21-session\agent_state.json` 存在
- [ ] **硬核①**：注释掉第一轮 call 重跑，第二轮仍答对

### JDK 21 侧验收

- [ ] **文本块**：把结束 `"""` 左移两格，观察到缩进/长度变化
- [ ] **record**：`Learner` 打印出来不是 `Learner@1a2b3c`，而是 `Learner[name=天宇, goal=...]`
- [ ] **虚拟线程**：`Thread.currentThread().isVirtual()` 打印 `true`
- [ ] 3 个虚拟线程并发跑完，三行输出都出现

---

## 2. 我卡在哪了，怎么解决的

| 卡点 | 报错原文 | 原因 | 解决 |
| --- | --- | --- | --- |
|  |  |  |  |

（常见原因见 `course/day01.md` §9 自查表）

---

## 3. 概念含糊清单

### AgentScope

- 

### JDK 21

- 

---

## 4. 自测 11 题打分

| # | 问题 | 答得出 |
| :-: | --- | :-: |
| 1 | ReActAgent vs HarnessAgent，何时不该用 Harness | ⬜ |
| 2 | 为什么钉 2.0.5 不用 latest | ⬜ |
| 3 | main 里 `.block()` 为什么不算坏实践 | ⬜ |
| 4 | 改 userId/sessionId 的后果 | ⬜ |
| 5 | 工作区与状态为何分开 | ⬜ |
| 6 | 改 AGENTS.md 为何免重启 | ⬜ |
| 7 | 文本块结束 `"""` 左移的后果 | ⬜ |
| 8 | record 自动生成什么，为何适合上下文 | ⬜ |
| 9 | 虚拟线程省的是什么 | ⬜ |
| 10 | 虚拟线程里为何优先 ReentrantLock | ⬜ |
| 11 | StructuredTaskScope 今天为何不能用 | ⬜ |
| 12 | JAVA_HOME 是 21，为何 javac 可能是 17 | ⬜ |
| 13 | 改了环境变量本窗口不生效的原因 | ⬜ |

---

## 5. 明天带什么问题来（D2：RuntimeContext vs AgentState + `var`）

- 

---

## 6. 一句话总结今天

> 

---

## 7. 打卡

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
git add -A
git commit -m "day01: 跑通 harness agent + record/文本块/虚拟线程"
```
