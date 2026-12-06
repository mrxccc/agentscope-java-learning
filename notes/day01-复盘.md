# Day 1 复盘 · 环境 / 心智模型 / 第一个 Agent

> 日期：2026-12-07　开始：21:00　结束：____
> 状态：⬜ 未开始　⬜ 进行中　✅ 已完成

---

## 1. 今晚我实际跑通了什么

（贴一句真实的程序输出，不要编）

```

```

**验收清单**（全打勾才算过关）

- [ ] `mvn compile` 成功，没报 `class file version 61`
- [ ] 第一轮 call 有回复
- [ ] 第二轮 call 能答出「你叫天宇，要准备 ReAct 分享」
- [ ] 项目下有 `.agentscope/workspace/`
- [ ] 有 `.agentscope/workspace/agents/note-taker/sessions/*.jsonl`
- [ ] `~/.agentscope/state/note-taker/alice/demo-session/agent_state.json` 存在
- [ ] **硬核**：注释掉第一轮 call 重跑，第二轮仍然答对

---

## 2. 我卡在哪了，怎么解决的

| 卡点 | 报错信息（原样贴） | 原因 | 解决方式 |
| --- | --- | --- | --- |
|  |  |  |  |

---

## 3. 哪个概念我还含糊

（明天开课前我按这个给你补 10 分钟）

- 

---

## 4. 自测六问答得怎么样

| # | 问题 | 我答得出吗 |
| :-: | --- | :-: |
| 1 | `ReActAgent` 和 `HarnessAgent` 的关系？何时不该用 Harness？ | ⬜ |
| 2 | 为什么 BOM 要钉 2.0.5 而不是 latest？ | ⬜ |
| 3 | `main` 里用 `.block()` 为什么不算坏实践？ | ⬜ |
| 4 | 改 `userId`/`sessionId` 会怎样？还记得上一轮吗？ | ⬜ |
| 5 | 工作区和状态为什么要分开存？ | ⬜ |
| 6 | 改 `AGENTS.md` 为什么不用重启？ | ⬜ |

---

## 5. 明天带什么问题来（D2：RuntimeContext vs AgentState）

- 

---

## 6. 一句话总结今天

> 

---

## 7. 打卡

```powershell
cd C:\Users\xcc\.dsh\bot\workspace
git add -A
git commit -m "day01: 跑通第一个 harness agent，验证状态落盘"
```
