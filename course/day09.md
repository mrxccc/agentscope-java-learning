# Day 9 · AgentStateStore 选型 + 多租户

> 日期：2026-12-16　预计 60 分钟
> JDK 21 落点：record 作主键 + `Optional` 链式处理
> 目标：知道状态存哪、怎么隔离租户
> 代码不需要 API key

---

# 一、30 秒看懂

```
AgentState（D2 讲的日记本）到底存在哪？
  → AgentStateStore 决定
     ├ InMemory     单测用
     ├ JsonFile     单机开发
     ├ Redis        多副本生产
     └ Mysql        要审计报表
```

**多租户的唯一做法**：把租户拼进 `(userId, sessionId)` 字符串。

---

# 二、四种 Store

| 实现 | 模块 | 用在 | 重启后还在吗 |
| --- | --- | --- | :-: |
| `InMemoryAgentStateStore` | core | 单测 | ❌ |
| `JsonFileAgentStateStore` | core | 单机开发（Harness 默认） | ✅ |
| `RedisAgentStateStore` | `extensions-redis` | **多副本生产** | ✅ |
| `MysqlAgentStateStore` | `extensions-mysql` | 要审计/报表 | ✅ |

**我实测的前两个**：

```
InMemory 读回: summary-s1
InMemory 新建实例后: (无)          ← 数据丢了
JsonFile 读回: summary-s1
JsonFile 新建实例后: summary-s1    ← 数据还在
```

**关键区别**：内存 store 随对象销毁；文件 store 落在 `root/{agentId}/{userId}/{sessionId}.json`。

**Redis vs Mysql 怎么选**：

| | Redis | MySQL |
| --- | --- | --- |
| 读写速度 | 快 | 慢 |
| 能否查历史/做报表 | ❌ | ✅ |
| 多副本共享 | ✅ | ✅ |
| 成本 | 内存贵 | 磁盘便宜 |

**结论**：默认 Redis；要审计或分析会话内容才上 MySQL。

---

# 三、多租户：唯一正确做法

## 3.1 存储只认二元组

```java
store.save(agentId, userId, sessionId, state);
```

三个参数，**没有租户位置**。所以必须自己拼。

## 3.2 拼接方案

```java
public record Slot(String tenantId, String agentId, String userId, String sessionId) {
    /** 拼成存储用的 userId */
    public String storeUserId()    { return tenantId + ":" + userId; }
    /** 拼成存储用的 sessionId */
    public String storeSessionId() { return agentId + ":" + sessionId; }
}
```

**为什么不把 agentId 拼进 userId**：`agentId` 在存储里本来就是独立参数（三级目录的顶层），拼进 userId 会变成四层，破坏框架的约定。

## 3.3 实测验证隔离

四个看似相似的槽位：

```
(t-001, ticket, alice, s1)  → user=t-001:alice  session=ticket:s1
(t-001, ticket, alice, s2)  → user=t-001:alice  session=ticket:s2   ← 不同会话
(t-002, ticket, alice, s1)  → user=t-002:alice  session=ticket:s1   ← 不同租户
(t-001, order,  alice, s1)  → user=t-001:alice  session=order:s1    ← 不同 agent
```

**distinct = 4 / 4 ✅ 全部隔离**

## 3.4 ⚠️ 拼接的坑

**分隔符必须不会出现在值里。**

```java
// ❌ 如果 tenantId 能包含 ":"，会碰撞
"t:001" + ":" + "alice"   →  "t:001:alice"
"t"     + ":" + "001:alice" →  "t:001:alice"   ← 撞了！
```

**三个防护手段**：

1. **校验租户 id 格式**（只允许 `[a-zA-Z0-9_-]`）
2. **用不可能出现的分隔符**（比如 `\u0001`）
3. **长度前缀**（`"5:t-001" + "3:alice"`）

生产环境推荐 1 + 3 组合。

---

# 四、换 Store 不改业务代码

我实测的同一段代码跑两种 store：

```java
AgentStateStore store = switch (kind) {
    case "memory" -> new InMemoryAgentStateStore();
    case "file"   -> new JsonFileAgentStateStore(dir);
    default -> throw new IllegalArgumentException(kind);
};
// 下面这段完全一样
write(store, "demo");
System.out.println(read(store, "demo"));
```

**输出**：

```
memory : summary-demo
file   : summary-demo
→ 业务代码没变，只换了 store 实现
```

**这就是「面向接口编程」的价值** —— D1 讲的「本地开发用文件、生产换 Redis」不是口号，是真的只改一行。

---

# 五、JDK 21 落点

## 5.1 record 作主键

```java
public record Slot(String tenantId, String agentId, String userId, String sessionId) {}
```

**为什么适合**：

| 需求 | record 是否满足 |
| --- | --- |
| 不可变（槽位不该被改） | ✅ final 字段 |
| 能作为 Map 的 key | ✅ 自动 `equals`/`hashCode` |
| 日志好看 | ✅ 自动 `toString` |

**换成普通 class 要写 30 行样板**，还容易漏 `hashCode`（放 Map 里就找不到了）。

## 5.2 `Optional` 链式处理

```java
Optional<AgentState> got = store.get(agentId, userId, sessionId, AgentState.class);
return got.map(AgentState::getSummary).orElse("(无)");
```

**对比老写法**：

```java
// ❌ 三层嵌套
AgentState st = store.get(...).orElse(null);
if (st != null) {
    String s = st.getSummary();
    if (s != null) return s;
}
return "(无)";
```

**`map` 的好处**：空值自动短路，不用判 null。

**常用组合**：

```java
store.get(...)
     .map(AgentState::getContext)     // 提取字段
     .filter(ctx -> !ctx.isEmpty())   // 过滤
     .map(List::size)                 // 转换
     .orElse(0);                      // 兜底
```

## 5.3 ⚠️ `Optional` 的两个反模式

```java
// ❌ 别这么写：isPresent + get 等于没用到 Optional
if (opt.isPresent()) return opt.get();

// ✅ 用 orElse / map
return opt.orElse(defaultVal);

// ❌ 别把 Optional 当字段或参数
private Optional<String> name;   // 字段用 null 更清楚
```

**`Optional` 只该用于「方法返回值可能为空」这一种场景。**

---

# 六、一页纸总结

## 6.1 选型决策树

```
单测？                 → InMemory
单机开发？             → JsonFile（默认）
多副本生产 + 要快？    → Redis
要审计/报表/查历史？   → MySQL
```

## 6.2 三条必记

| # | 结论 |
| --- | --- |
| 1 | 多租户只能靠**拼字符串**进 `(userId, sessionId)`，没有租户参数 |
| 2 | 拼接必须防碰撞：校验格式 + 安全分隔符 |
| 3 | 换 store 只改构造那一行，业务代码不动 |

---

# 七、动手验证

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
. .\tools\check-env.ps1
cd code\day09-state-store
mvn -q compile exec:java "-Dexec.mainClass=course.day09.StoreDemo"
```

**要看到**：

- [ ] InMemory 新建实例后读到 `(无)`
- [ ] JsonFile 新建实例后读到 `summary-s1`
- [ ] `distinct = 4 / 4 ✅`
- [ ] memory 和 file 输出一样

## 改一处代码

把 `Slot.storeUserId()` 改成只返回 `userId`（不带租户）：

```java
public String storeUserId() { return userId; }
```

重跑，看 `distinct` 变成几。

**这说明什么**：

>

---

# 八、自测

1. 四种 store 分别用在什么场景？重启后数据还在吗？
2. 存储只有几个参数？租户怎么进去？
3. 拼字符串做 key 有什么风险？三种防护手段是什么？
4. 为什么 agentId 不拼进 userId？
5. 换 store 为什么不用改业务代码？
6. record 作主键比普通 class 好在哪？
7. `Optional.map` 相比 `if (x != null)` 好在哪？
8. `Optional` 的两个反模式是什么？

---

# 八之二、自测答案

**1. 四种 store 各用在哪？重启后还在吗？**
InMemory → 单测，丢失。JsonFile → 单机开发，保留。Redis → 多副本生产，保留。MySQL → 要审计报表，保留。✅ 实测前两个：内存新建实例读 `(无)`，文件读 `summary-s1`。

**2. 存储只有几个参数？租户怎么进去？**
三个：`agentId` / `userId` / `sessionId`，**没有租户参数**。
只能拼进字符串：`storeUserId() = tenantId + ":" + userId`。

**3. 拼 key 有什么风险？三种防护手段？**
值里含分隔符会碰撞：`"t:001"+"alice"` 和 `"t"+"001:alice"` 撞上。
防护：① 校验 id 格式只允许 `[a-zA-Z0-9_-]`；② 用不可能出现的分隔符（如 `\u0001`）；③ 长度前缀 `"5:t-001"`。

**4. 为什么 agentId 不拼进 userId？**
`agentId` 在存储里是独立参数（三级目录顶层）。拼进 `userId` 会变成四层，破坏框架约定。
正确做法：`agentId` 走 `storeSessionId()` 或原参数，租户只拼 `userId`。

**5. 换 store 为什么不用改业务代码？**
因为都实现 `AgentStateStore` 接口。业务代码只调 `save`/`get`，不知道底层是内存还是文件。
✅ 实测：同一段代码跑 memory 和 file，输出完全一样。

**6. record 作主键比普通 class 好在哪？**
不可变（final + 自动生成）+ 自带 `equals`/`hashCode`（能当 Map key）+ 自带 `toString`（日志可读）。
普通 class 要写 30 行样板，漏 `hashCode` 放 Map 里就找不到。

**7. `Optional.map` 相比 `if (x != null)` 好在哪？**
空值自动短路，不用三层嵌套。
`store.get(...).map(AgentState::getSummary).orElse("(无)")` 一行搞定，老写法要三层判断。

**8. `Optional` 的两个反模式？**
① `if (opt.isPresent()) return opt.get()` —— 等于没用 Optional，该用 `orElse`/`map`。
② 把 `Optional` 当字段或方法参数 —— 字段用 `null` 更清楚。
**只在「方法返回值可能为空」时用。**

---

# 九、复盘

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
git add -A
git commit -m "day09: StateStore 选型 + 多租户槽位"
```

---

# 附：卡住自查

| 症状 | 原因 | 解决 |
| --- | --- | --- |
| 换了 store 读不到数据 | 两个 store 指向不同目录 | 检查构造参数 |
| 租户间串数据 | 拼接时漏了 tenantId | 检查 `storeUserId()` |
| key 碰撞 | 值里含分隔符 | 校验格式或用长度前缀 |
| `get` 返回空 | agentId/userId/sessionId 有一个不对 | 三处都要对 |

---

> **明天 D10**：结构化输出
> 今天讲「状态存哪」，明天讲「怎么让模型返回强类型对象」。
> JDK 21 侧：record + 泛型 `Class<T>` 反射。
