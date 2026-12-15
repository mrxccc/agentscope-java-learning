# Day 9 复盘 · StateStore 选型 + 多租户

> 日期：2026-12-16　实际用时：____ min
> 状态：⬜ 未开始　⬜ 进行中　✅ 已完成

---

## 1. 跑通了什么

```

```

### 验收

- [ ] InMemory 新建实例后读到 `(无)`
- [ ] JsonFile 新建实例后读到 `summary-s1`
- [ ] `distinct = 4 / 4 ✅`
- [ ] memory 和 file 输出一样

---

## 2. 三句话总结

| # | 问题 | 我的答案 |
| :-: | --- | --- |
| 1 | 四种 store 各用在哪 |  |
| 2 | 租户怎么进存储 |  |
| 3 | 为什么换 store 不用改业务代码 |  |

---

## 3. 改代码实验

**把 `storeUserId()` 改成只返回 `userId` 后，`distinct` 变成几？**

>

**这说明什么？**

>

---

## 4. 拼接的坑

**如果 tenantId 能包含 `:`，会出什么问题？**

>

**三种防护手段：**

1. 
2. 
3. 

---

## 5. 自测 8 题

| # | 问题 | 答出 |
| :-: | --- | :-: |
| 1 | 四种 store 场景 | ⬜ |
| 2 | 租户怎么进存储 | ⬜ |
| 3 | 拼接风险与防护 | ⬜ |
| 4 | agentId 为何不拼进 userId | ⬜ |
| 5 | 换 store 不改代码的原因 | ⬜ |
| 6 | record 作主键的好处 | ⬜ |
| 7 | Optional.map 的好处 | ⬜ |
| 8 | Optional 两个反模式 | ⬜ |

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
git commit -m "day09: StateStore 选型 + 多租户槽位"
```
