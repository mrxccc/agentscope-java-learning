package course.day02;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.state.AgentState;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.memory.compaction.CompactionConfig;

import java.nio.file.Path;
import java.util.List;

/**
 * Day 2 · RuntimeContext vs AgentState —— 全书最重要的一张表。
 *
 * <p>今天不调模型（省 key 额度），全部用本地断言验证。三个实验：
 *
 * <ol>
 *   <li><b>实验 A</b>：RuntimeContext 是「一次性」的，call 结束就丢</li>
 *   <li><b>实验 B</b>：AgentState 是「持久」的，跨 call、跨进程都在</li>
 *   <li><b>实验 C</b>：同一个 userId 不同 sessionId = 两段独立记忆</li>
 * </ol>
 *
 * <p>JDK 21 落点：{@code var} 的类型推断 —— 重点是<b>什么时候不该用</b>。
 */
public class ContextVsState {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        System.out.println("=== Day 2 · RuntimeContext vs AgentState ===\n");

        experimentA_contextIsPerCall();
        experimentB_stateIsDurable();
        experimentC_slotIsThePair();
        jdk21_varRules();

        System.out.printf("%n=== 结果：%d 通过，%d 失败 ===%n", passed, failed);
        if (failed > 0) System.exit(1);
    }

    /**
     * 实验 A：RuntimeContext 是请求作用域的，call 结束就丢。
     *
     * <p>关键观察：你在 ctx 里 put 的东西，只有这一次 call 能看到。
     * 下一次 call 即使传「同一个」RuntimeContext 对象，也不保证还在。
     */
    private static void experimentA_contextIsPerCall() {
        section("实验 A：RuntimeContext 是「一次性」的");

        // record 当上下文载荷 —— 不可变、自带 equals/toString
        record RequestInfo(String traceId, String scene) {}

        RuntimeContext ctx = RuntimeContext.builder()
                .userId("alice")
                .sessionId("s-a")
                .put(RequestInfo.class, new RequestInfo("trace-001", "demo"))
                .build();

        RequestInfo got = ctx.get(RequestInfo.class);
        check("ctx 里能拿回刚 put 的对象", got != null && "trace-001".equals(got.traceId()));

        // 新建一个 ctx（模拟下一次请求），同名 key 拿不到
        RuntimeContext ctx2 = RuntimeContext.builder()
                .userId("alice")
                .sessionId("s-a")
                .build();
        check("新 ctx 拿不到上次 put 的对象（不跨请求）", ctx2.get(RequestInfo.class) == null);

        // RuntimeContext.empty() 也没有
        check("RuntimeContext.empty() 的 attributes 为空",
                RuntimeContext.empty().getExtra().isEmpty());

        // 业务对象靠 Class 当 key，所以同类型只能存一个（不带 name 的重载）
        ctx.put(RequestInfo.class, new RequestInfo("trace-002", "demo2"));
        check("同类型 put 会覆盖，不是追加",
                "trace-002".equals(ctx.get(RequestInfo.class).traceId()));

        // 带 name 的重载可以存多个同类型
        record Note(String text) {}
        ctx.put("note-1", Note.class, new Note("第一条"));
        ctx.put("note-2", Note.class, new Note("第二条"));
        check("带 name 的重载可存多个同类型",
                "第一条".equals(ctx.get("note-1", Note.class).text())
                        && "第二条".equals(ctx.get("note-2", Note.class).text()));

        // getExtra 能看到全部（包括按类型存的）
        System.out.println("    ctx.getExtra() 内容: " + ctx.getExtra().keySet());
    }

    /**
     * 实验 B：AgentState 是会话作用域，跨 call、跨进程都在。
     *
     * <p>用 JsonFileAgentStateStore 手动存一次、读一次，证明它真的落盘。
     */
    private static void experimentB_stateIsDurable() throws Exception {
        section("实验 B：AgentState 是「持久」的");

        Path stateDir = Path.of(System.getProperty("java.io.tmpdir"), "agentscope-day02-state");
        var store = new io.agentscope.core.state.JsonFileAgentStateStore(stateDir);

        // 造一个 state
        AgentState st = AgentState.builder()
                .sessionId("s-b")
                .userId("alice")
                .build();
        st.setSummary("alice 在学 AgentScope，已经跑通 D1");
        st.setCurIter(3);

        // 存
        store.save("note-taker", "alice", "s-b", st);

        // 读（模拟另一个进程）
        var loaded = store.get("note-taker", "alice", "s-b", AgentState.class);
        check("state 落盘后能读回", loaded.isPresent());
        check("summary 保住了",
                loaded.map(s -> s.getSummary().contains("D1")).orElse(false));
        check("curIter 保住了", loaded.map(s -> s.getCurIter() == 3).orElse(false));
        check("userId/sessionId 作为槽位坐标一起存",
                loaded.map(s -> "alice".equals(s.getUserId())
                        && "s-b".equals(s.getSessionId())).orElse(false));

        // 槽位不同 = 查不到
        check("换 sessionId 查不到（槽位就是 (agentId, userId, sessionId)）",
                store.get("note-taker", "alice", "s-other", AgentState.class).isEmpty());

        // 列出 session —— ⚠️ 这个方法名有误导性
        // 实测（2.0.5）：
        //   listSessionIds("agent-A")  →  ["alice"]   ← 返回的是 userId 列表！
        //   listSessionIds("alice")    →  []           ← 传 userId 拿不到
        // 方法名说 sessionIds，实际返回的是一级子目录名（即 userId）。
        // 目录结构是 root/{agentId}/{userId}/{sessionId}.json
        var ids = store.listSessionIds("note-taker");
        check("listSessionIds(agentId) 返回的是 userId 列表（方法名有误导）",
                ids.contains("alice"));

        System.out.println("    state 目录: " + store.getRootDirectory().toAbsolutePath());
        System.out.println("    实际落盘结构: root/{agentId}/{userId}/{sessionId}.json");
        System.out.println("    ⚠️ listSessionIds(agentId) 实际返回 userId 列表，不是 sessionId 列表");
        System.out.println("    AgentState 有的字段: summary / context / replyId / curIter /");
        System.out.println("                        permissionContext / toolContext / tasksContext / planModeContext");
    }

    /**
     * 实验 C：(userId, sessionId) 才是槽位，光 userId 相同不算同一段记忆。
     */
    private static void experimentC_slotIsThePair() {
        section("实验 C：槽位是 (userId, sessionId) 这一对");

        record Slot(String userId, String sessionId) {}

        Slot a1 = new Slot("alice", "s1");
        Slot a2 = new Slot("alice", "s2");
        Slot b1 = new Slot("bob", "s1");

        check("同 userId 同 sessionId → 同一槽位", a1.equals(new Slot("alice", "s1")));
        check("同 userId 不同 sessionId → 不同槽位", !a1.equals(a2));
        check("不同 userId 同 sessionId → 不同槽位", !a1.equals(b1));

        System.out.println("    所以：换 sessionId 就等于换一段记忆，agent 完全不认得上一轮。");
        System.out.println("    多租户要靠自己拼：" + new Slot("tenant-a:alice", "agent-x:s1"));
    }

    /**
     * JDK 21：var 的边界。
     *
     * <p>var 只省「写在左边」的类型，不省「读代码时需要的类型信息」。
     */
    private static void jdk21_varRules() {
        section("JDK 21 落点：var 什么时候该用、什么时候不该用");

        // ✅ 该用：右边已经把类型写清楚了
        var ctx = RuntimeContext.builder().userId("alice").sessionId("s").build();
        var msgs = List.of(new UserMessage("hi"));
        var path = Path.of("/tmp/x");

        check("var 推出来的类型正确", ctx.getClass().getSimpleName().equals("RuntimeContext"));
        check("var 对 List 推成 List<UserMessage>", msgs.get(0) instanceof UserMessage);
        check("var 对 Path 也有效", path.toString().endsWith("x"));

        // 注意：这里**故意不 build agent**
        // HarnessAgent.builder().model("deepseek:...") 在 .model() 那一刻就会去解析 provider
        // 没有 key 直接抛异常。这个细节 D1 没暴露，因为 D1 一定配了 key。
        // 教训：builder 链不是"只组装"，有些 setter 有副作用（会立刻创建对象）。
        var builder = HarnessAgent.builder()
                .name("t")
                .workspace(Path.of("/tmp/x"))
                .compaction(CompactionConfig.builder().triggerMessages(30).keepMessages(10).build());
        check("var 对 builder 链有效（不 build，避免触发 model 解析）", builder != null);

        // ❌ 不该用 1：右边是泛型工厂或返回 Object
        var raw = java.util.Map.of("a", 1, "b", 2);   // Map<String,Integer>，但看不出
        // 这里如果右边是 Collections.emptyList()，var 会推成 List<Object>，后面全崩

        // ❌ 不该用 2：数字字面量
        var count = 0;        // int，不是 long
        var big = 3000000000L; // 不加 L 直接溢出

        // ❌ 不该用 3：方法返回值类型不明显时
        // var result = someService.query(...);   // 读代码的人得跳进去看

        System.out.println("    var 三条铁律：");
        System.out.println("      1. 右边类型一眼可见 → 用（builder 链、new、显式泛型）");
        System.out.println("      2. 右边是泛型工厂/多态返回 → 别用（Collections.emptyList() 会推成 List<Object>）");
        System.out.println("      3. 数字字面量 → 别用（var x = 0 是 int，不是 long）");
        System.out.println("    记住：var 是给「读代码的人」省事的，不是给「写代码的人」省事的。");
    }

    // ---------- 极简断言工具 ----------

    private static void section(String title) {
        System.out.println("\n--- " + title + " ---");
    }

    private static void check(String desc, boolean ok) {
        if (ok) {
            passed++;
            System.out.println("  ✅ " + desc);
        } else {
            failed++;
            System.out.println("  ❌ " + desc);
        }
    }
}
