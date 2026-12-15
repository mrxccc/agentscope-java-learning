# Day 8 复盘 · Middleware

> 日期：2026-12-15　实际用时：____ min
> 状态：⬜ 未开始　⬜ 进行中　✅ 已完成

---

## 1. 跑通了什么

```

```

### 验收

- [ ] 第一轮：`onModelCall` 1 次，`onActing` 0 次
- [ ] 第二轮：`onModelCall` 2 次，`onActing` 1 次
- [ ] 看得懂 `onActing` 嵌在 `onModelCall` 内部
- [ ] 做过短路实验

---

## 2. 一句话总结

| # | 问题 | 我的答案 |
| :-: | --- | --- |
| 1 | Middleware vs Hook 的核心区别 |  |
| 2 | 五个位置各自的用途 |  |
| 3 | `onActing` 为什么是嵌套的 |  |

---

## 3. 最反直觉的一点

>

---

## 4. 实测统计

| 轮次 | onModelCall | onActing |
| --- | :-: | :-: |
| 第一轮（无工具） |  |  |
| 第二轮（有工具） |  |  |

**为什么第二轮是 2 次？**

>

---

## 5. 自测 8 题

| # | 问题 | 答出 |
| :-: | --- | :-: |
| 1 | Middleware vs Hook | ⬜ |
| 2 | onActing 嵌套关系 | ⬜ |
| 3 | onSystemPrompt 为何无 next | ⬜ |
| 4 | 限流该用哪个方法 | ⬜ |
| 5 | @FunctionalInterface 作用 | ⬜ |
| 6 | 何时自定义函数式接口 | ⬜ |
| 7 | order() 的意义 | ⬜ |
| 8 | 一轮带工具各触发几次 | ⬜ |

---

## 6. 卡在哪

| 卡点 | 现象 | 解决 |
| --- | --- | --- |
|  |  |  |

---

## 7. 打卡

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
git add -A
git commit -m "day08: Middleware 五个切入位置"
```
