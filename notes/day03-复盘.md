# Day 3 复盘 · 细粒度事件流 + 流式 REPL + switch 模式匹配

> 日期：2026-12-10　实际用时：____ min
> 状态：⬜ 未开始　⬜ 进行中　✅ 已完成

---

## 1. 今天跑通了什么

（贴真实输出，特别是 REPL 的交互）

```

```

### 验收清单

- [ ] `EventTypesDemo` 跑通，看到 **31 种** `AgentEventType`
- [ ] `StreamingRepl` 跑通（需要 key），文字**一个字一个字**出来
- [ ] `/events` 打开后看到 `MODEL_CALL_START` / `TEXT_BLOCK_DELTA` 等
- [ ] 做过 print vs println 的对比实验

---

## 2. 三句话总结

| # | 问题 | 我的答案 |
| :-: | --- | --- |
| 1 | `streamEvents()` 和 `stream()` 的区别？ |  |
| 2 | 为什么接口上找不到 `streamEvents`？ |  |
| 3 | 打字机效果靠哪三样东西？ |  |

---

## 3. 今天最反直觉的一点

（提示：可能是"两套事件系统"或者"我先判断指南错了，其实是我查得不全"）

>

---

## 4. switch 模式匹配：17 和 21 的对比

**JDK 17 我会怎么写？**

```java

```

**JDK 21 怎么写？**

```java

```

**好在哪？**

>

---

## 5. 自测 8 题

| # | 问题 | 答出 |
| :-: | --- | :-: |
| 1 | 两套方法的返回类型 | ⬜ |
| 2 | 接口 vs 具体类 | ⬜ |
| 3 | 31 和 6 | ⬜ |
| 4 | 打字机用哪个事件、print 还是 println | ⬜ |
| 5 | 为什么要 default | ⬜ |
| 6 | when 守卫 | ⬜ |
| 7 | blockLast vs block | ⬜ |
| 8 | 一次 call 模型被调用几次 | ⬜ |

---

## 6. 卡在哪

| 卡点 | 报错/现象 | 解决 |
| --- | --- | --- |
|  |  |  |

---

## 7. 明天带什么问题（D4：@Tool 注解工具 + 虚拟线程）

- 

---

## 8. 打卡

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
git add -A
git commit -m "day03: 细粒度事件流 + 流式 REPL + switch 模式匹配"
```
