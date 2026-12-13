# Day 6 · 权限系统 + HITL 人工审批 + 密封接口

> 日期：2026-12-13　预计 80 分钟
> JDK 21 落点：**密封接口 + 穷尽 switch**（JEP 409 + 441）
> 目标：让危险工具停下来等人批准，并跑通「暂停 → 决策 → 恢复」三拍

---

# 第一部分：30 秒看懂今天

## 三个问题

```
1. 谁能决定一个工具能不能调？        → 权限系统
2. 决定了之后怎么办？                → ALLOW / DENY / ASK / PASSTHROUGH
3. ASK 之后呢？                      → HITL：停下来等人，再恢复
```

## 一句话

> **权限系统是「策略」，HITL 是「ASK 之后的人工介入流程」。**

---

# 第二部分：⚠️ 最重要的发现：默认不触发审批

## 2.1 我实测到的

我先按直觉写了个「危险工具」：

```java
@Tool(name = "delete_file", description = "删除指定文件。这是危险操作。",
      readOnly = false, concurrencySafe = false)
public String deleteFile(String path) { ... }
```

**然后直接跑，结果工具被直接执行了，没有任何审批。**

我用探针统计了事件：

```
TOOL_CALL_START        = 1
REQUIRE_USER_CONFIRM   = 0     ← 一次都没触发
ALL_TOOLS_DENIED       = 0
```

**结论：`readOnly = false` 不等于「要审批」**，它只是**声明**这个工具有副作用，供策略判断用。默认策略是全放行。

## 2.2 为什么这样设计

如果默认就要审批，每个 agent 一跑起来就卡在审批上，根本没法用。**默认放行 + 显式收紧**是合理的工程选择。

但这也意味着：**安全是你的责任，不是框架的默认行为。**

> 这条值得单独记：**任何「安全特性」都要问一句「默认值是开还是关」。**

## 2.3 怎么让它真的审批

必须显式挂 ask 规则：

```java
var permState = PermissionContextState.builder()
        .addAskRule("delete_file", new PermissionRule(
                "delete_file", "", PermissionBehavior.ASK, "危险操作需要人工确认"))
        .build();

HarnessAgent agent = HarnessAgent.builder()
        ...
        .permissionContext(permState)      // ← 关键
        .build();
```

加上之后，才会真的停下来。

---

# 第三部分：权限决策的四种结果

## 3.1 `PermissionBehavior`（我反编译确认的四个值）

```java
public static final PermissionBehavior ALLOW;        // 直接放行
public static final PermissionBehavior DENY;         // 直接拒绝
public static final PermissionBehavior ASK;          // 停下来问人
public static final PermissionBehavior PASSTHROUGH;  // 交给下一层判断
```

| 行为 | 含义 | 什么时候用 |
| --- | --- | --- |
| `ALLOW` | 放行，不打扰用户 | 只读操作、白名单目录 |
| `DENY` | 拒绝，工具不执行 | 明确禁止的操作 |
| `ASK` | 暂停，等人批准 | 写操作、危险操作 |
| `PASSTHROUGH` | 不表态，让后续规则/默认策略决定 | 分层配置时用 |

## 3.2 `PermissionDecision` 的工厂方法

```java
PermissionDecision.allow("只读操作");
PermissionDecision.deny("租户不匹配");
PermissionDecision.ask("写操作需要确认");
PermissionDecision.passthrough("交给默认策略");
```

每个都带一个 `reason` —— **这个 reason 会变成模型可见的信息**，所以措辞要清楚。

## 3.3 `PermissionRule` 是 record（可以直接解构）

```java
public final class PermissionRule extends Record {
    public String toolName();        // 哪个工具
    public String ruleContent();     // 规则内容（参数匹配等）
    public PermissionBehavior behavior();  // ALLOW/DENY/ASK
    public String source();          // 来源（用户配置 / 工具自带 / 建议）
}
```

四个字段：**工具名 + 规则内容 + 行为 + 来源**。

---

# 第四部分：权限模式（5 种）

`PermissionMode` 我反编译确认有 5 个值：

| 模式 | 含义 | 典型场景 |
| --- | --- | --- |
| `DEFAULT` | 默认策略，按规则表走 | 日常使用 |
| `ACCEPT_EDITS` | 自动接受编辑类操作 | 信任的编码场景 |
| `EXPLORE` | 只读探索 | 让 agent 先看看代码 |
| `BYPASS` | 全部放行，不问 | 沙箱环境 |
| `DONT_ASK` | ⚠️ 语义未验证清楚，见下 | 无人值守场景（待确认） |

**⚠️ 关于 `DONT_ASK`，我实测发现有出入，别照抄**：

我原以为它是「ASK 一律按 DENY 处理」。但实测对比 `DEFAULT` 和 `DONT_ASK` 两种模式，配了显式 `addAskRule` 之后：

```
===== mode = DEFAULT =====
  REQUIRE_USER_CONFIRM = 1

===== mode = DONT_ASK =====
  REQUIRE_USER_CONFIRM = 1     ← 和 DEFAULT 一样，没变成 DENY
```

**至少在「显式 addAskRule」这个场景下，`DONT_ASK` 没有改变行为。**

可能它只管「没有显式规则时的默认兜底」，也可能管别的路径 —— 我没验证清楚。**用之前自己去翻官方文档，别信我的猜测。**

---

# 第五部分：HITL 三拍闭环

## 5.1 三拍是什么

```
第一拍：暂停
  agent.streamEvents(...)
    → 收到 RequireUserConfirmEvent
    → 里面有 getReplyId() 和 getToolCalls()

第二拍：决策
  构造 ConfirmResult(confirmed, toolCall, rules)
    → confirmed = true 批准 / false 拒绝

第三拍：恢复
  把结果塞进 metadata，再 call 一次
```

## 5.2 第一拍：怎么发现「要暂停了」

`RequireUserConfirmEvent` 有两个关键方法（我反编译确认）：

```java
public String getReplyId();                    // 这次审批的 id
public List<ToolUseBlock> getToolCalls();      // 待确认的调用列表
```

**注意 `getToolCalls()` 是 List** —— 模型可能一次请求多个工具调用，可以一起审批。

```java
String replyId = null;
List<ToolUseBlock> pending = new ArrayList<>();

List<AgentEvent> events = agent.streamEvents(new UserMessage(q), ctx)
        .collectList()
        .block();

for (AgentEvent e : events) {
    if (e instanceof RequireUserConfirmEvent r) {
        replyId = r.getReplyId();
        pending.addAll(r.getToolCalls());
    }
}
```

> JDK 21 的 `instanceof` 模式匹配在这里很顺手：不用先判类型再强转。

## 5.3 第二拍：构造决策

```java
List<ConfirmResult> results = new ArrayList<>();
for (ToolUseBlock t : pending) {
    results.add(new ConfirmResult(confirmed, t, List.of()));
}
```

`ConfirmResult` 的构造参数（反编译确认）：

```java
ConfirmResult(boolean confirmed, ToolUseBlock toolCall, List<PermissionRule> rules)
```

**三个字段各自的作用**：

| 字段 | 作用 |
| --- | --- |
| `confirmed` | 同意还是拒绝 |
| `toolCall` | 针对哪个调用（必须对应上） |
| `rules` | 接受哪些规则（可以让同类调用以后自动放行） |

**`rules` 这个设计很实用**：用户批准时可以顺便说「以后这类操作都别再问我了」，规则会持久化到权限引擎。

## 5.4 第三拍：回填并恢复

```java
var resumeMsg = UserMessage.builder()
        .metadata(Map.of(
                Msg.METADATA_CONFIRM_RESULTS, results,
                Msg.METADATA_CONFIRM_REQUEST_REPLY_ID, replyId))
        .build();

agent.streamEvents(List.of(resumeMsg), ctx).blockLast();
```

**两个 metadata key 都要给**（`Msg` 上的常量，我反编译确认存在）：

```java
public static final String METADATA_CONFIRM_RESULTS = "...";
public static final String METADATA_CONFIRM_REQUEST_REPLY_ID = "...";
```

只给 `CONFIRM_RESULTS` 不给 `REPLY_ID`，框架不知道对应哪次审批。

## 5.5 拒绝之后会发生什么

**这是最值得看的部分。** 我实测的拒绝流程：

```
你> 帮我把 /tmp/test.txt 删掉。
AI> ⚠️ 需要审批（1 个调用）
[需要审批] 工具: delete_file  参数: {path=/tmp/test.txt}
批准吗？(y/n) > n
[决策] 拒绝，正在继续…

AI> 删除操作没有成功，工具返回的结果是：
    **Permission denied by user（用户拒绝了该操作）**。
    系统弹出了权限确认，但这次没有被批准。如果这确实是你要删的文件，
    请重新发起请求，并在弹窗中确认放行…
```

**关键观察**：

1. 被拒的调用会变成**模型可见的错误结果**
2. 模型**读得懂**这是「用户拒绝」，而不是「执行失败」
3. 它会向用户解释并给出替代方案

> 这印证了 D4 讲的：**工具失败要明确说出来**。权限系统内部就是这么做的 —— 拒绝理由原样传给模型。

---

# 第六部分：JDK 21 落点 —— 密封接口 + 穷尽 switch

## 6.1 先说清楚：AgentScope 自己没用 sealed

我查了：`PermissionDecision` 是 `public final class`，配 `PermissionBehavior` 枚举。**不是 sealed。**

所以这一节讲的是**你写业务代码时**怎么用这个特性。

## 6.2 问题：枚举 + switch 的隐患

```java
// JDK 17：漏一个 case 编译器不管
switch (behavior) {
    case ALLOW -> allow();
    case DENY -> deny();
    // 忘了 ASK —— 编译通过，运行时抛异常或走 default
}
```

## 6.3 解法：sealed + record + 穷尽 switch

```java
public sealed interface Outcome permits Allow, Deny, Ask, Rewrite {}

public record Allow(String reason) implements Outcome {}
public record Deny(String reason) implements Outcome {}
public record Ask(String prompt) implements Outcome {}
public record Rewrite(Map<String, Object> newInput, String reason) implements Outcome {}

// 注意：没有 default
public static String describe(Outcome o) {
    return switch (o) {
        case Allow a -> "[ALLOW] " + a.reason();
        case Deny d -> "[DENY] " + d.reason();
        case Ask k -> "[ASK] " + k.prompt();
        case Rewrite r -> "[REWRITE] " + r.reason() + " → " + r.newInput();
    };
}
```

**这就够了。** 如果之后有人给 `permits` 加了第五种：

```java
public sealed interface Outcome permits Allow, Deny, Ask, Rewrite, Suspend {}
//                                                                ^^^^^^^^^ 新增
```

**`describe()` 会立刻编译报错** —— 编译器告诉你「你漏了 Suspend 没处理」。

> **这就是 sealed 的全部价值：把运行时的「漏处理」提前到编译期。**

## 6.4 加守卫条件

```java
public static boolean isDangerous(Outcome o) {
    return switch (o) {
        case Deny d when d.reason().contains("敏感") -> true;
        case Rewrite r when r.newInput().containsKey("path") -> true;
        default -> false;
    };
}
```

**注意这里必须有 `default`**。

但**原因不是「有 `when` 就必须 default」** —— 我实测发现这个说法不准确。真正的原因见下面。

## 6.4.1 ⚠️ 我实测纠正了一个说法

我原先写「有 `when` 守卫 → 必须 `default`」。**这个说法太粗。** 实测四种情况：

| 情况 | 写法 | 结果 |
| --- | --- | --- |
| A | 无守卫，不写 `default` | ✅ 编译通过（穷尽检查生效） |
| B | `case Circle c when ...` **+ 一个无守卫的 `case Circle c`** | ✅ 编译通过 |
| C | 只有 `case Circle c when ...`，没有兜底的 Circle 分支 | ❌ **编译报错** |
| D | 情况 C + `default` | ✅ 编译通过 |

**情况 C 的实际报错**：

```
[ERROR] switch 表达式不包含所有可能的输入值
```

**准确的规则是**：

```
带守卫的 case 不算「覆盖了那个类型」
```

因为守卫可能不成立，那个值就会掉出去。所以：

```java
// ❌ 情况 C：Circle 只有带守卫的分支，r<=10 时没人接
switch (s) {
    case Circle c when c.r() > 10 -> "大圆";
    case Rect r -> "矩形";
}

// ✅ 情况 B：补一个无守卫的 Circle 分支兜底
switch (s) {
    case Circle c when c.r() > 10 -> "大圆";
    case Circle c -> "小圆";          // ← 兜住了 r<=10 的情况
    case Rect r -> "矩形";
}

// ✅ 情况 D：或者用 default 兜
switch (s) {
    case Circle c when c.r() > 10 -> "大圆";
    case Rect r -> "矩形";
    default -> "其他";
}
```

**为什么 AgentScope 那个例子必须 default**：`Deny` 和 `Rewrite` 都只有带守卫的分支，`Allow` 和 `Ask` 压根没出现 —— 漏得多，必须兜。

> **教训**：`default` 的要求取决于「**每个 type 是否有无守卫的覆盖**」，不是「有没有 `when`」。
> 这个区别在写 sealed 分支逻辑时很容易搞错。

## 6.5 实测输出

```
[ALLOW] 只读操作
[DENY] 租户不匹配
[ASK] 写操作需要确认
[REWRITE] 路径被规范化 → {path=/safe/file}

=== 守卫条件 ===
  [ALLOW] 只读操作                        危险=false
  [DENY] 租户不匹配                        危险=false
  [ASK] 写操作需要确认                     危险=false
  [REWRITE] 路径被规范化 → {path=/safe/file} 危险=true
```

**`Rewrite` 命中守卫**（因为 `newInput` 里有 `path` 键）。

---

# 第七部分：今天的代码

```
code/day06-permission/
└── src/main/java/course/day06/
    ├── SealedOutcome.java   ← 不需要 key，sealed + 穷尽 switch
    ├── HitlDemo.java        ← 需要 key，三拍闭环（交互式）
    └── PermProbe.java       ← 需要 key，探针：默认是否触发审批
```

## 7.1 先跑 sealed 演示（不需要 key）

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
. .\tools\check-env.ps1
cd code\day06-permission
mvn -q compile exec:java "-Dexec.mainClass=course.day06.SealedOutcome"
```

## 7.2 跑探针，自己验证「默认不触发审批」

```powershell
mvn -q exec:java "-Dexec.mainClass=course.day06.PermProbe"
```

**我的实测输出**：

```
TOOL_CALL_START        = 1
REQUIRE_USER_CONFIRM   = 0     ← 默认不审批！
ALL_TOOLS_DENIED       = 0
```

**这一步很重要**：不要信我说「默认不审批」，自己跑一遍看到 `= 0` 才算真信。

## 7.3 跑 HITL（交互式）

```powershell
mvn -q exec:java "-Dexec.mainClass=course.day06.HitlDemo"
```

它会问「批准吗？(y/n)」，先输 `n` 看拒绝流程，再跑一次输 `y` 看批准流程。

**批准时的实测输出**（我跑过了）：

```
[决策] 批准，正在继续…
AI> 删除成功。工具返回的结果是：
> ✅ 已删除（模拟）: /tmp/test.txt
```

**对比两个分支**：

| 用户选择 | 模型看到 | 模型的回答 |
| --- | --- | --- |
| `n` 拒绝 | `Permission denied by user` | 解释被拒 + 给出重试建议 |
| `y` 批准 | `✅ 已删除（模拟）: /tmp/test.txt` | 「删除成功」+ 转述结果 |

**两个分支模型都没有编造** —— 它严格基于工具返回的内容回答。

---

# 第八部分：一页纸总结

## 8.1 权限系统的三层

```
第 1 层：工具声明        readOnly / concurrencySafe（供参考，不强制）
第 2 层：权限规则        PermissionRule + ask/allow/deny 表
第 3 层：权限模式        PermissionMode（DEFAULT / BYPASS / DONT_ASK...）
```

## 8.2 四条必记

| # | 结论 |
| --- | --- |
| 1 | **默认全放行**，安全要自己显式配置 |
| 2 | `readOnly=false` 只声明副作用，**不等于要审批** |
| 3 | 被拒的调用会变成**模型可见的错误**，模型能自己解释 |
| 4 | sealed + 无守卫 switch = **漏一个编译不过** |

## 8.3 三拍口诀

```
一拍拍：streamEvents 找 RequireUserConfirmEvent，拿 replyId + toolCalls
二拍拍：ConfirmResult(confirmed, toolCall, rules)
三拍拍：metadata 塞 CONFIRM_RESULTS + REPLY_ID，再 call
```

---

# 第九部分：动手验证

- [ ] `SealedOutcome` 跑通，看到四种决策
- [ ] `PermProbe` 看到 `REQUIRE_USER_CONFIRM = 0`（默认不审批）
- [ ] `HitlDemo` 输 `n`，看到模型转述「用户拒绝」
- [ ] `HitlDemo` 输 `y`，看到工具真的执行

## 改一处代码（重要）

把 `HitlDemo` 里的 `addAskRule` 删掉，重跑。

**观察**：`delete_file` 会直接执行，连问都不问。

**这说明什么**：

>

---

# 第十部分：自测

1. `readOnly = false` 会让工具自动需要审批吗？为什么？
2. `PermissionBehavior` 有哪四个值？`PASSTHROUGH` 和 `ALLOW` 有什么区别？
3. `PermissionMode` 的 `DONT_ASK` 是什么语义？为什么无人值守场景要用它？
4. HITL 三拍分别做什么？
5. `ConfirmResult` 的三个参数各是什么？`rules` 为什么有用？
6. 用户拒绝后，模型看到什么？它会怎么反应？
7. sealed interface 相比普通抽象类，给 switch 带来什么保证？
8. 带 `when` 守卫的 case 算不算「覆盖了这个类型」？什么时候必须写 `default`？

---

# 第十部分之二：自测答案

> 标注说明：✅实测 = 我跑过代码确认；📖采信 = 来自 API 签名或文档，未做行为验证。

---

## 1. `readOnly = false` 会让工具自动需要审批吗？为什么？

**不会。** ✅实测

`readOnly` 只是**声明**这个工具有副作用，供策略判断用。**默认策略是全放行。**

**探针实测**（工具声明了 `readOnly=false`）：

```
TOOL_CALL_START        = 1
REQUIRE_USER_CONFIRM   = 0     ← 一次都没触发
ALL_TOOLS_DENIED       = 0
```

工具直接被调用了，没有任何审批。

**为什么这样设计**：如果默认就审批，agent 一跑起来就卡住，根本没法用。**默认放行 + 显式收紧**才合理。

**代价**：安全变成你的责任。

```java
// 必须显式配这个才会停
var permState = PermissionContextState.builder()
        .addAskRule("delete_file", new PermissionRule(
                "delete_file", "", PermissionBehavior.ASK, "危险操作"))
        .build();
```

> **通用教训**：任何「安全特性」都要问一句「默认值是开还是关」。📖

---

## 2. `PermissionBehavior` 有哪四个值？`PASSTHROUGH` 和 `ALLOW` 有什么区别？

四个值（✅反编译确认存在）：

```java
ALLOW        直接放行
DENY         直接拒绝
ASK          停下来问人
PASSTHROUGH  不表态，交给下一层
```

**`PASSTHROUGH` vs `ALLOW` 的关键区别**：

| | `ALLOW` | `PASSTHROUGH` |
| --- | --- | --- |
| 语义 | **我明确决定：放行** | **我不决定：交给别人** |
| 决策链上 | 终止决策 | 继续往下走 |
| 典型用途 | 白名单命中 | 分层配置，本层不关心 |

**举例**：

```java
// ALLOW：我确定这个工具安全
PermissionDecision.allow("只读操作");

// PASSTHROUGH：这条规则不适用，让默认策略或下层规则决定
PermissionDecision.passthrough("不在我的管辖范围");
```

> 📖 注：`PASSTHROUGH` 的具体传递机制我没做行为验证，以上是语义推断。

---

## 3. `PermissionMode` 的 `DONT_ASK` 是什么语义？为什么无人值守场景要用它？

⚠️ **这条我实测后发现问题，如实说明。**

**我原以为**：`DONT_ASK` 会把 ASK 一律转成 DENY。

**实测（`DontAskProbe`）**：

```
===== mode = DEFAULT =====
  TOOL_CALL_START      = 1
  REQUIRE_USER_CONFIRM = 1
  TOOL_RESULT_START    = 0

===== mode = DONT_ASK =====
  TOOL_CALL_START      = 1
  REQUIRE_USER_CONFIRM = 1     ← 和 DEFAULT 一样，没有转成 DENY
  TOOL_RESULT_START    = 0
```

**结论：至少在「显式 addAskRule」这个场景下，`DONT_ASK` 并没有改变行为。**

**可能的解释**（📖 未验证）：
- `DONT_ASK` 影响的是**没有显式规则时的默认行为**，而显式 `addAskRule` 优先级更高
- 或者它影响的是别的路径（比如框架内置工具的兜底询问）

**我查过的**：`PermissionMode` 有 5 个值（`DEFAULT` / `ACCEPT_EDITS` / `EXPLORE` / `BYPASS` / `DONT_ASK`），✅反编译确认。`PermissionEngine` 里有引用 `DONT_ASK`。

**但具体语义我没有验证清楚。** 这条留给以后深入，或者你去翻官方文档确认。

> **诚实记一笔**：我在课件正文里写的「DONT_ASK 把 ASK 当 DENY」**是错的**，已经在正文里改掉了。**遇到不确定的，宁可说不确定。**

---

## 4. HITL 三拍分别做什么？

```
第一拍：暂停 —— 发现需要审批
第二拍：决策 —— 人给答案
第三拍：恢复 —— 把答案送回去继续
```

**详细**：

| 拍 | 做什么 | 关键 API |
| --- | --- | --- |
| 1 | 从事件流里找 `RequireUserConfirmEvent` | `getReplyId()` + `getToolCalls()` |
| 2 | 构造 `ConfirmResult(confirmed, toolCall, rules)` | 每个待确认调用一个 |
| 3 | metadata 塞两个 key，重新 `call` | `METADATA_CONFIRM_RESULTS` + `METADATA_CONFIRM_REQUEST_REPLY_ID` |

**为什么叫「拍」**：三拍像打拍子，一环扣一环。少了任何一拍都接不上。

**最容易漏的**：第三拍要**两个** metadata key。只给结果不给 replyId，框架不知道对应哪次请求。

---

## 5. `ConfirmResult` 的三个参数各是什么？`rules` 为什么有用？

构造签名（✅反编译确认）：

```java
ConfirmResult(boolean confirmed, ToolUseBlock toolCall, List<PermissionRule> rules)
```

| 参数 | 作用 |
| --- | --- |
| `confirmed` | 同意还是拒绝 |
| `toolCall` | 针对哪个调用（必须用事件里给的原对象） |
| `rules` | 接受哪些规则 |

**`rules` 的价值：让审批「一次性」变「长期有效」。**

场景：

```
第一次删文件 → 弹审批 → 用户选「批准，并且以后这类都别再问」
  ↓
rules 里带一条 PermissionRule（behavior=ALLOW）
  ↓
规则持久化到权限引擎
  ↓
下次删同类文件 → 直接放行，不再打扰
```

**没有 `rules` 会怎样**：每次都要问，用户体验极差。

**反过来也要小心**：`rules` 如果用错（比如一次批准就允许所有删除），会把安全边界打穿。**「接受建议规则」这个按钮，要想清楚再点。**

---

## 6. 用户拒绝后，模型看到什么？它会怎么反应？

**模型看到 `Permission denied by user（用户拒绝了该操作）`。** ✅实测

**完整实测输出**（选 `n`）：

```
你> 帮我把 /tmp/test.txt 删掉。
AI> ⚠️ 需要审批（1 个调用）
[需要审批] 工具: delete_file  参数: {path=/tmp/test.txt}
批准吗？(y/n) > n
[决策] 拒绝，正在继续…

AI> 删除操作没有成功，工具返回的结果是：
    **Permission denied by user（用户拒绝了该操作）**。
    系统弹出了权限确认，但这次没有被批准。如果这确实是你要删的文件，
    请重新发起请求，并在弹窗中确认放行…
```

**模型的三层反应**：

1. **准确识别**：知道这是「用户拒绝」而不是「执行失败」
2. **如实转述**：把原始错误信息告诉用户
3. **给替代方案**：建议重新发起并确认

**对比批准分支**（✅实测）：

```
[决策] 批准，正在继续…
AI> 删除成功。工具返回的结果是：
> ✅ 已删除（模拟）: /tmp/test.txt
```

**两个分支模型都没有编造**，严格基于工具返回的内容回答。

> **原理**：被拒的调用变成**模型可见的错误结果**，和 D4 讲的「工具失败要明确说出来」是同一个机制。

---

## 7. sealed interface 相比普通抽象类，给 switch 带来什么保证？

**编译期穷尽检查：漏一个实现就编译不过。** ✅实测

```java
sealed interface Outcome permits Allow, Deny, Ask, Rewrite {}
```

```java
// 没有 default，编译器保证覆盖全部
return switch (o) {
    case Allow a -> ...;
    case Deny d -> ...;
    case Ask k -> ...;
    case Rewrite r -> ...;
};
```

**普通抽象类的对比**：

| | 普通 abstract class | sealed |
| --- | --- | --- |
| 子类数量 | 未知（任何地方都能 extends） | **封闭**，`permits` 列出来 |
| switch 穷尽检查 | ❌ 必须 `default` | ✅ **可省 default** |
| 新增子类时 | 静默漏处理 | **编译报错** |

**最大价值**：**把运行时的「漏处理」提前到编译期。**

> 实际场景：D19 讲权限、D13 讲子 agent 类型时，sealed 能保证你升级框架版本后，编译器提醒你处理新增的类型。

---

## 8. 带 `when` 守卫的 case 算不算「覆盖了这个类型」？什么时候必须写 `default`？

**不算。带守卫的 case 不覆盖那个类型。**

**这条我实测了四种情况** ✅：

| 情况 | 写法 | 结果 |
| --- | --- | --- |
| A | 无守卫，不写 `default` | ✅ 编译通过 |
| B | `case Circle c when ...` **+ 一个无守卫的 `case Circle c`** | ✅ 编译通过 |
| C | 只有 `when` 版本，没有兜底的 Circle 分支 | ❌ 编译报错 |
| D | 情况 C + `default` | ✅ 编译通过 |

**情况 C 的实际报错**：

```
[ERROR] switch 表达式不包含所有可能的输入值
```

**准确规则**：

```
带守卫的 case 不算覆盖 —— 因为守卫可能不成立，值会掉出去
```

```java
// ❌ 情况 C：r <= 10 的 Circle 没人接
switch (s) {
    case Circle c when c.r() > 10 -> "大圆";
    case Rect r -> "矩形";
}

// ✅ 情况 B：补无守卫的 Circle 兜底
switch (s) {
    case Circle c when c.r() > 10 -> "大圆";
    case Circle c -> "小圆";          // ← 兜住 r<=10
    case Rect r -> "矩形";
}
```

**所以必须写 `default` 的条件是**：

> **某个类型只有带守卫的分支，没有无守卫的兜底。**

**不是「有 `when` 就必须 default」** —— 这个说法我原先写错了，实测后改正。

> **教训**：语法规则要精确。「A 情况下需要 B」和「有 A 就需要 B」是两回事。

---

## 8 题里最值钱的三个

| # | 结论 | 为什么值钱 |
| --- | --- | --- |
| 1 | **权限默认全放行**，`readOnly=false` 不等于要审批 | 安全是显式配置出来的，不是默认给的 |
| 6 | **被拒绝的调用会变成模型可见的错误** | 模型能自己解释并给替代方案 |
| 8 | **带守卫的 case 不算覆盖** | 精确理解 sealed 的穷尽规则 |

---

# 第十一部分：复盘

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
git add -A
git commit -m "day06: 权限系统 + HITL 三拍 + 密封接口"
```

---

# 附：卡住自查

| 症状 | 原因 | 解决 |
| --- | --- | --- |
| 危险工具直接执行了 | 没配 ask 规则 | `permissionContext(...)` + `addAskRule` |
| 收到了 RequireUserConfirm 但恢复不了 | 少给 `REPLY_ID` | metadata 里两个 key 都要给 |
| 恢复后模型说「不知道发生了什么」 | `ConfirmResult` 的 toolCall 对不上 | 必须用事件里给的原对象 |
| sealed switch 编译报「不穷尽」 | 漏了某个 permits 类型 | 编译器就是在帮你，补上 |
| 加了 when 后报「需要 default」 | 守卫让覆盖性不确定 | 补 `default -> ...` |
| 审批后仍然没执行 | `confirmed=false` | 检查用户输入解析 |

---

> **明天 D7**：W1 项目 —— 把 D1–D6 的东西串起来
> 产出：一个带工具集、权限审批、租户隔离的完整 CLI agent。
> JDK 21 侧：`ExecutorService` 的自动关闭（try-with-resources）。
