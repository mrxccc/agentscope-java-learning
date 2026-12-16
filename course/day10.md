# Day 10 · 结构化输出

> 日期：2026-12-16　预计 50 分钟
> JDK 21 落点：record 作 DTO + 泛型 `Class<T>` 反射
> 目标：让模型直接返回强类型对象，不用自己解析 JSON

---

# 一、30 秒看懂

```
老办法：让模型输出 JSON → 自己 JsonNode 解析 → 手写映射
新办法：agent.call(msgs, Weather.class) → 直接拿 Weather 对象
```

**一行代码的差别，省掉整个解析层。**

---

# 二、怎么用

## 2.1 定义目标类型

```java
public record Weather(String location, int temperature, String condition, boolean willRain) {}
```

**用 record 的理由**：不可变 + 自动 `toString`/`equals` + 无需样板。

## 2.2 调用时传 `Class<T>`

```java
Msg m = agent.call(new UserMessage("旧金山多云，18度，不会下雨"), Weather.class).block();

if (m.hasStructuredData()) {
    Weather w = m.getStructuredData(Weather.class);
}
```

**注意返回值还是 `Msg`**，不是 `Weather`。要自己 `getStructuredData()` 取。

## 2.3 实测结果

```
=== 1. 单层 record ===
  Weather[location=旧金山, temperature=18, condition=多云, willRain=false]

=== 2. 嵌套 record ===
  Article[title=AgentScope 上手笔记, tags=[Java, Agent, 框架],
          author=Author[name=张三, role=架构师], wordCount=1500]
  作者: 张三 / 架构师
  标签: [Java, Agent, 框架]
```

**嵌套 record 也支持**，包括 `List<String>`。

---

# 三、框架怎么做到的

## 3.1 两条路

| 模型能力 | 框架做法 |
| --- | --- |
| 支持原生 `response_format`（OpenAI / DashScope） | 直接传 JSON Schema |
| 不支持（部分模型） | 降级成合成工具 `generate_response` |

**`ReActAgent.STRUCTURED_OUTPUT_TOOL_NAME` 这个常量就是降级方案的痕迹**（我反编译确认存在）。

**调用方代码不变** —— 这是 2.0 做得干净的一处。

## 3.2 `hasStructuredData()` 要判

```java
if (m != null && m.hasStructuredData()) {
    Weather w = m.getStructuredData(Weather.class);
}
```

**为什么会失败**：
- 模型没按 schema 输出
- 降级方案下工具调用被拒
- 内容太复杂解析不了

**必须判**，否则 `getStructuredData` 返回 null。

---

# 四、JDK 21 落点

## 4.1 record 作 DTO

普通 class 要写：字段 + 构造器 + getter + `equals` + `hashCode` + `toString`（约 40 行）。
record 一行。

**关键**：record 的字段名就是 JSON 的 key。所以**命名要符合业务语义**，别用 `f1`、`f2`。

## 4.2 泛型 `Class<T>` + 反射

```java
public <T> Msg call(List<Msg> msgs, Class<T> responseType);
```

**为什么传 `Class<T>` 而不是 `T`**：Java 泛型擦除，必须靠 `Class` 对象在运行时拿到类型信息，才能生成 Schema 和反序列化。

```java
// 这就是为什么不能这么写
<T> T call(List<Msg> msgs);   // ❌ 运行时拿不到 T 是什么
```

## 4.3 record 模式解构处理结果

```java
if (raw instanceof Weather(String loc, int temp, String cond, boolean rain)) {
    System.out.printf("%s %d°C %s%n", loc, temp, cond);
    if (rain) System.out.println("记得带伞");
}
```

**实测输出**：

```
地区=北京 温度=22°C 天气=下雨 要带伞
→ 有雨，记得带伞
```

**价值**：一次拆出所有字段，直接写业务逻辑。比连续调 4 次 getter 干净。

**⚠️ 但只在需要「判断类型 + 解构」时才用**。如果静态类型已经是 `Weather`，直接调访问器更清楚。

---

# 五、一页纸总结

## 5.1 三步

```java
1. record Weather(...) {}
2. Msg m = agent.call(msgs, Weather.class).block();
3. if (m.hasStructuredData()) Weather w = m.getStructuredData(Weather.class);
```

## 5.2 三条必记

| # | 结论 |
| --- | --- |
| 1 | 返回的还是 `Msg`，要自己 `getStructuredData()` |
| 2 | 必须判 `hasStructuredData()`，可能失败 |
| 3 | 传 `Class<T>` 是因为泛型擦除，运行时需要类型信息 |

---

# 六、动手验证

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
. .\tools\check-env.ps1
cd code\day10-structured-output
mvn -q compile exec:java "-Dexec.mainClass=course.day10.StructuredDemo"
```

要看到三个 `Weather[...]` / `Article[...]` 输出。

## 改一处代码

把 `Weather` 的 `int temperature` 改成 `String temperature`，重跑。

**观察**：能成功吗？为什么？

>

---

# 七、自测

1. 结构化输出的三步是什么？
2. 返回值是什么类型？怎么取到目标对象？
3. 为什么要判 `hasStructuredData()`？
4. 模型不支持原生 `response_format` 时框架怎么做？
5. 为什么方法签名要传 `Class<T>` 而不是直接用 `T`？
6. record 作 DTO 比普通 class 好在哪？
7. record 模式解构什么时候该用、什么时候不该用？

---

# 八、自测答案

**1. 三步？**
定义 record → `call(msgs, X.class)` → `getStructuredData(X.class)`。

**2. 返回类型？怎么取？**
还是 `Msg`。用 `m.getStructuredData(Weather.class)` 取。✅

**3. 为什么判 `hasStructuredData()`？**
可能失败：模型没按 schema 输出、降级方案下工具被拒、内容解析不了。不判会拿到 null。

**4. 不支持原生 response_format 怎么办？**
降级成合成工具 `generate_response`（常量 `ReActAgent.STRUCTURED_OUTPUT_TOOL_NAME`）。调用方代码不变。

**5. 为什么传 `Class<T>`？**
Java 泛型擦除。运行时必须靠 `Class` 对象拿类型信息，才能生成 Schema 和反序列化。直接写 `<T> T call(...)` 编译后 T 就没了。

**6. record 比普通 class 好在哪？**
省 40 行样板（字段+构造器+getter+equals+hashCode+toString）。字段名直接当 JSON key。

**7. record 模式解构何时用？**
需要「判断类型 + 一次拆多个字段」时用。静态类型已知时直接调访问器更清楚。

---

# 九、复盘

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
git add -A
git commit -m "day10: 结构化输出 + record 反射"
```

---

# 附：卡住自查

| 症状 | 原因 | 解决 |
| --- | --- | --- |
| `hasStructuredData()` 为 false | 模型没按 schema | 加 sysPrompt 强调「严格按结构」 |
| 字段全 null | 字段名和 JSON key 不匹配 | 检查 record 字段名 |
| 编译错 | 没传 `Class` | `call(msgs, X.class)` |
| 嵌套类型失败 | 内部类型不是 record | 内部也改成 record |

---

> **明天 D11**：Spring Boot + WebFlux SSE
> 今天在 CLI 里拿结构化数据，明天把它包成 HTTP 流式接口。
> JDK 21 侧：文本块写 SSE 模板。
