# Day 2 复盘 · RuntimeContext vs AgentState + 三个动词

> 日期：2026-12-08　开始：____　结束：____　实际用时：____ min
> 状态：⬜ 未开始　⬜ 进行中　✅ 已完成

---

## 1. 今天实际跑通了什么

（贴真实输出）

```

```

### 验收清单

- [ ] `ContextVsState` 跑出「18 通过，0 失败」
- [ ] `ThreeVerbs` 跑通（需要 key），看到 call / stream / observe 三者差别
- [ ] 找到 `%TEMP%\agentscope-day02-state\note-taker\alice\s-b.json`，打开看过内容
- [ ] 说出 `AgentState` 至少 5 个字段
- [ ] 说出 6 个 `EventType`

---

## 2. 今天拆穿的三处文档错误（这是今天的重点）

| # | 指南写的 | 实际是什么 | 你怎么发现的 |
| :-: | --- | --- | --- |
| 1 | `streamEvents()` | `stream()` |  |
| 2 | 32 种事件 | 6 个 EventType |  |
| 3 | `listSessionIds` 列 session | 返回 userId 列表 |  |

**你从这三条里学到的方法是什么？**

>

---

## 3. 卡在哪了

| 卡点 | 报错原文 | 原因 | 解决 |
| --- | --- | --- | --- |
|  |  |  |  |

---

## 4. 自测 12 题

| # | 问题 | 答得出 |
| :-: | --- | :-: |
| 1 | 为什么不能只有一个容器（两个矛盾） | ⬜ |
| 2 | 两者各存什么，放错会怎样 | ⬜ |
| 3 | 哪个字段让 agent 记住上一轮 | ⬜ |
| 4 | 槽位是几个坐标 | ⬜ |
| 5 | 租户信息为什么不能进 AgentState | ⬜ |
| 6 | 用户 A/B 共用实例为何不串台 | ⬜ |
| 7 | call vs stream | ⬜ |
| 8 | observe vs call | ⬜ |
| 9 | EventType 几个值 | ⬜ |
| 10 | `var list = Collections.emptyList()` 是什么类型 | ⬜ |
| 11 | `var count = 0` 什么类型 | ⬜ |
| 12 | 该不该用 var 的判断标准 | ⬜ |

---

## 5. 明天带什么问题（D3：事件流 + 流式 REPL + switch 模式匹配）

- 

---

## 6. 一句话总结今天

> 

---

## 7. 打卡

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
git add -A
git commit -m "day02: RuntimeContext vs AgentState + 三个动词 + var 边界"
```
