# Day 6 复盘 · 权限系统 + HITL + 密封接口

> 日期：2026-12-13　实际用时：____ min
> 状态：⬜ 未开始　⬜ 进行中　✅ 已完成

---

## 1. 今天跑通了什么

（贴真实输出）

```

```

### 验收

- [ ] `SealedOutcome` 跑通，四种决策都打印出来
- [ ] `PermProbe` 看到 `REQUIRE_USER_CONFIRM = 0`
- [ ] `HitlDemo` 输 `n`，模型转述「用户拒绝」
- [ ] `HitlDemo` 输 `y`，工具真的执行

---

## 2. 三句话总结

| # | 问题 | 我的答案 |
| :-: | --- | --- |
| 1 | 为什么危险工具默认不会触发审批？ |  |
| 2 | HITL 三拍分别做什么？ |  |
| 3 | sealed 给 switch 带来什么保证？ |  |

---

## 3. 今天最反直觉的一点

>

---

## 4. 默认值的陷阱

**我实测的**：

```
TOOL_CALL_START        = ___
REQUIRE_USER_CONFIRM   = ___
```

**`readOnly = false` 到底意味着什么？**

>

---

## 5. 拒绝分支 vs 批准分支

| 用户选择 | 模型看到什么 | 模型怎么回答 |
| --- | --- | --- |
| n（拒绝） |  |  |
| y（批准） |  |  |

**这说明了什么原则？**

>

---

## 6. 自测 8 题

| # | 问题 | 答出 |
| :-: | --- | :-: |
| 1 | readOnly=false 会自动审批吗 | ⬜ |
| 2 | PermissionBehavior 四个值 | ⬜ |
| 3 | DONT_ASK 的语义 | ⬜ |
| 4 | 三拍各做什么 | ⬜ |
| 5 | ConfirmResult 三个参数 | ⬜ |
| 6 | 拒绝后模型看到什么 | ⬜ |
| 7 | sealed 的保证 | ⬜ |
| 8 | 有 when 为什么必须 default | ⬜ |

---

## 7. 卡在哪

| 卡点 | 报错/现象 | 解决 |
| --- | --- | --- |
|  |  |  |

---

## 8. 明天 D7（W1 项目）

**要做什么**：把 D1–D6 串成一个完整 CLI agent

我的清单（自己列）：

- [ ] 
- [ ] 
- [ ] 

---

## 9. 打卡

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
git add -A
git commit -m "day06: 权限系统 + HITL 三拍 + 密封接口"
```
