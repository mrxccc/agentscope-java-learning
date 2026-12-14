# Day 7 · W1 项目：完整工单 Agent

> 日期：2026-12-14　预计 90 分钟
> JDK 21 落点：`ExecutorService` 自动关闭（try-with-resources）
> 目标：把 D1–D6 串成一个能跑的 CLI，而不是六个 demo

---

# 一、项目做了什么

一个工单助手，四个能力：

```
alice 说：「我有哪些工单？」     → 查（只读，直接答）
alice 说：「把 TK-001 关掉」     → 写（要审批，人点 y/n）
bob 用同一个 agent 实例          → 只能看到自己的（租户隔离）
三个人同时提问                    → 虚拟线程并发，互不串台
```

**验收标准**：这四件事都能跑通。

---

# 二、六天各贡献什么

| 天 | 用在哪 | 代码位置 |
| --- | --- | --- |
| D1 | `HarnessAgent` + 工作区 + 压缩 | `W1App.main` |
| D2 | `RuntimeContext` 三元组槽位 | `ctx` 构造 |
| D3 | `streamEvents` + `TEXT_BLOCK_DELTA` 打字机 | `render()` |
| D4 | `@Tool` 三种形态（只读/写/阻塞） | `ProjectTools` |
| D5 | 参数注入 + 租户隔离 | `UserContext` 注入 |
| D6 | 权限 + HITL 三拍 | `handle()` |

**关键认知**：这六样不是并列的六个知识点，而是一条链路：

```
请求 → RuntimeContext(坐标) → Agent 读 AgentState(历史)
                             → 模型决定调工具
                             → 权限检查(ASK?) → 人审批 → 执行工具(注入身份)
                             → 流式返回
```

---

# 三、⚠️ 今天踩到的坑：权限上下文的作用域

**这是 D6 没讲到的。**

D6 我以为：配了 `addAskRule("close_ticket")`，只有 `close_ticket` 要审批。

**实测**：

```
只配 close_ticket 的 ask 规则 → 问「我有哪些工单？」
  TOOL_CALL_START      = 1
  REQUIRE_USER_CONFIRM = 1     ← list_tickets 也被要求审批！
```

**规则**：

> **一旦配了 `permissionContext`，没有显式规则的工具有都变成 ASK。**

**修法**：只读工具必须显式 allow。

```java
PermissionContextState.builder()
        .addAllowRule("list_tickets", ALLOW)   // ← 必须写
        .addAllowRule("get_ticket",   ALLOW)
        .addAllowRule("now_time",     ALLOW)
        .addAskRule("close_ticket",   ASK)
        .addAskRule("create_ticket",  ASK)
        .build();
```

加完之后再验证：

```
  REQUIRE_USER_CONFIRM = 0     ← 只读不再打扰
  TOOL_RESULT_START    = 1     ← 工具正常执行
```

> **教训**：**「配置了策略」和「只对指定项生效」是两回事。**
> 很多框架的默认行为是「配置即接管」——一旦你提供策略，没覆盖的部分就走兜底。
> 上线前必须验证「没配的那部分会怎样」。

---

# 四、JDK 21 落点：ExecutorService 自动关闭

## 4.1 JDK 17 的写法

```java
ExecutorService pool = Executors.newFixedThreadPool(3);
try {
    for (var task : tasks) pool.submit(task);
} finally {
    pool.shutdown();
    if (!pool.awaitTermination(10, TimeUnit.SECONDS)) {
        pool.shutdownNow();      // ← 忘了这句就线程泄漏
    }
}
```

**三行收尾代码，每处都可能忘。**

## 4.2 JDK 21 的写法

```java
try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
    for (var task : tasks) pool.submit(task);
}   // ← 自动 shutdown + await
```

**`ExecutorService` 从 JDK 19 起实现了 `AutoCloseable`**（JEP 431 的一部分）。

**`close()` 的语义**：

```
1. shutdown()（不再接新任务）
2. 等所有已提交任务完成（无超时）
3. 若当前线程被中断，则 shutdownNow()
```

## 4.3 ⚠️ 一个必须知道的差异

`close()` **没有超时**。如果某个任务卡死，`try-with-resources` 会**一直等下去**。

```java
// 需要超时就用老写法
try {
    ...
} finally {
    pool.shutdown();
    pool.awaitTermination(30, TimeUnit.SECONDS);   // ← 显式超时
}
```

**选择标准**：

| 场景 | 用什么 |
| --- | --- |
| 任务确定会结束（HTTP、DB、文件） | `try-with-resources` |
| 可能有死循环 / 不可信代码 | 显式 `awaitTermination` + 超时 |

---

# 五、代码结构

```
code/day07-w1-project/
└── src/main/java/course/day07/
    ├── ProjectTools.java   ← 5 个工具（3 只读 + 2 写）+ UserContext
    └── W1App.java           ← 主程序：REPL + 审批 + 并发演示
```

## 5.1 `ProjectTools` 的五个工具

| 工具 | readOnly | 权限 | 演示什么 |
| --- | :-: | --- | --- |
| `list_tickets` | ✅ | ALLOW | 只看自己的（注入 userId） |
| `get_ticket` | ✅ | ALLOW | 按 id 查，越权返回"查不到" |
| `now_time` | ✅ | ALLOW | 阻塞 200ms（D4 三形态） |
| `close_ticket` | ❌ | **ASK** | 写操作要审批 |
| `create_ticket` | ❌ | **ASK** | 写操作要审批 |

## 5.2 数据结构的租户隔离

```java
// key = "tenantId:userId:ticketId"
db.put("t-001:alice:TK-001", new Ticket(...));
```

**为什么用拼接而不是嵌套 Map**：一个 key 就能定位，不需要三层遍历。代价是要保证分隔符不会出现在值里。

---

# 六、怎么跑

## 6.1 环境

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
. .\tools\check-env.ps1
cd code\day07-w1-project
mvn -q compile
```

## 6.2 交互式

```powershell
mvn -q exec:java "-Dexec.mainClass=course.day07.W1App"
```

**命令**：

```
/events    开关事件详情
/parallel  跑并发演示（3 个用户同时提问）
/exit      退出
```

**建议的验证顺序**：

```
1. 我有哪些工单？           → 直接答，不弹审批
2. 把 TK-001 关掉           → 弹审批，输 n → 模型说被拒
3. 把 TK-001 关掉           → 弹审批，输 y → 模型说已关闭
4. 我有哪些工单？           → TK-001 状态变成"已关闭"
5. /parallel                → 三个用户并发，各自只看自己的
```

## 6.3 并发演示的意义

```
[alice @ t-001] 你（alice）的工单: TK-001 | 打印不出东西 | 已关闭 ...
[bob @ t-001]   你（bob）的工单: TK-003 | 申请新笔记本 | 待处理
[carol @ t-002] 你（carol）没有工单
```

**三件事同时验证了**：

1. **虚拟线程并发**（`newVirtualThreadPerTaskExecutor`）
2. **租户隔离**（carol 在 t-002，看不到 t-001 的数据）
3. **状态独立**（三人的 sessionId 不同，各自独立记忆）

---

# 七、一页纸总结

## 7.1 架构图

```
┌─────────────────────────────────────────┐
│ W1App (REPL)                            │
│  ├─ 读输入 → handle()                    │
│  ├─ streamEvents → render() (D3 打字机)  │
│  └─ 遇审批 → 三拍闭环 (D6)               │
└─────────────────────────────────────────┘
              ↓
┌─────────────────────────────────────────┐
│ HarnessAgent (D1)                       │
│  ├─ workspace + compaction              │
│  ├─ toolkit (5 个工具, D4)               │
│  └─ permissionContext (D6)              │
└─────────────────────────────────────────┘
              ↓ 按 (agentId,userId,sessionId) 定位
┌─────────────────────────────────────────┐
│ AgentState (D2)  ← 对话历史              │
└─────────────────────────────────────────┘
              ↓ 工具里按类型注入
┌─────────────────────────────────────────┐
│ UserContext (D5)  ← userId/tenant/admin │
└─────────────────────────────────────────┘
```

## 7.2 五条必记

| # | 结论 |
| --- | --- |
| 1 | **配了 permissionContext，未显式规则的工具有都变 ASK** |
| 2 | 虚拟线程并发 + try-with-resources = 零收尾代码 |
| 3 | `close()` **没有超时**，卡死会一直等 |
| 4 | 租户隔离靠注入的 `UserContext`，模型无法伪造 |
| 5 | 被拒的调用变成模型可见的错误，模型会自己解释 |

---

# 八、自测

1. 为什么只配了 `close_ticket` 的 ask 规则，`list_tickets` 也被要求审批？
2. `try-with-resources` 关闭 `ExecutorService` 时做了什么？它的缺陷是什么？
3. 三个用户并发时，为什么不会串台？列出所有起作用的机制。
4. 如果 carol（t-002）问「TK-001 是什么状态」，会发生什么？
5. 把 `UserContext` 从 `RuntimeContext` 里去掉，程序会怎样？
6. `/parallel` 里为什么不需要手动 `shutdown()`？

---

# 九、复盘

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
git add -A
git commit -m "day07: W1 项目完成"
```

---

# 附：卡住自查

| 症状 | 原因 | 解决 |
| --- | --- | --- |
| 只读工具也弹审批 | 配了 permissionContext 但没 allow | 显式 `addAllowRule` |
| 注入参数是 null | 没 `put(UserContext.class, ...)` | 检查 ctx 构造 |
| 并发时串台 | sessionId 相同 | 每个用户独立 sessionId |
| 审批后没恢复 | 少给 `REPLY_ID` | metadata 两个 key 都要 |
| `close()` 卡住 | 有任务不结束 | 改显式 `awaitTermination` |

---

> **明天 D8**：Middleware —— 五个切入位置
> 今天用的是「框架提供的扩展点」，明天学「自己插进框架内部」。
> JDK 21 侧：函数式接口 + `@FunctionalInterface`。
