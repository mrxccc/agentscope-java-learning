# Day 2 复盘 · RuntimeContext vs AgentState

> 日期：2026-12-09　实际用时：____ min
> 状态：⬜ 未开始　⬜ 进行中　✅ 已完成

---

## 1. 一句话说清两者区别

（用自己的话，不许抄课件）

>

---

## 2. 动手验收

- [ ] `ContextVsState` 跑出「18 通过，0 失败」
- [ ] 打开过 `agent_state.json`，数清 `context` 有几条
- [ ] `ThreeVerbs` 跑通（有 key 才做，可选）

**贴一下你的真实输出：**

```

```

---

## 3. 核心三问（答不出就回去重读）

| # | 问题 | 我的答案 |
| :-: | --- | --- |
| 1 | 为什么不能只有一个容器？两个矛盾是什么？ |  |
| 2 | agent「记住」上一轮的真相是什么？ |  |
| 3 | 落盘是几级目录？分别代表什么？ |  |

---

## 4. 今天最反直觉的一点

（比如：agent 并没有"记住"，是历史被重发了）

>

---

## 5. 自测打分

| 章节 | 问题 | 答出 |
| --- | --- | :-: |
| 概念 | 两个矛盾 | ⬜ |
| 概念 | 一句话区别 | ⬜ |
| 概念 | 租户为何不能进 AgentState | ⬜ |
| AgentState | context 是什么类型 | ⬜ |
| AgentState | "记住"的真相 | ⬜ |
| AgentState | 三级目录 | ⬜ |
| AgentState | 说 5 个字段 | ⬜ |
| 动词 | call vs stream | ⬜ |
| 动词 | observe 为什么重要 | ⬜ |
| 动词 | EventType 有几个 | ⬜ |
| JDK 21 | emptyList 的 var 陷阱 | ⬜ |
| JDK 21 | `var count = 0` 类型 | ⬜ |
| JDK 21 | 该不该用 var 的标准 | ⬜ |

---

## 6. 卡在哪

| 卡点 | 报错/现象 | 怎么解决的 |
| --- | --- | --- |
|  |  |  |

---

## 7. 明天带什么问题（D3：事件流 + switch 模式匹配）

- 

---

## 8. 打卡

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
git add -A
git commit -m "day02: RuntimeContext vs AgentState 完成"
```
