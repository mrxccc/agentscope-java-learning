package course.day09;

import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.state.InMemoryAgentStateStore;
import io.agentscope.core.state.JsonFileAgentStateStore;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Day 9 · 存储选型 + 多租户槽位拼接
 *
 * <p>三种 store 对比，以及「租户怎么拼进二元组」。
 *
 * <p>不需要 API key。
 */
public class StoreDemo {

    /** 多租户槽位。用 record 作主键 —— 不可变 + 自带 equals。 */
    public record Slot(String tenantId, String agentId, String userId, String sessionId) {
        /** 拼成存储用的二元组。 */
        public String storeUserId() { return tenantId + ":" + userId; }
        public String storeSessionId() { return agentId + ":" + sessionId; }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== 1. InMemory vs JsonFile ===\n");
        compareStores();

        System.out.println("\n=== 2. 槽位拼接（多租户） ===\n");
        slotDemo();

        System.out.println("\n=== 3. 换 store 不改业务代码 ===\n");
        sameCodeDifferentStore();
    }

    /** 内存 vs 文件：唯一区别是「重启后还在不在」。 */
    private static void compareStores() throws Exception {
        // 内存
        AgentStateStore mem = new InMemoryAgentStateStore();
        write(mem, "s1");
        System.out.println("  InMemory 读回: " + read(mem, "s1"));
        System.out.println("  InMemory 新建实例后: " + read(new InMemoryAgentStateStore(), "s1")
                + "  ← 数据丢了");

        // 文件
        Path dir = Path.of(System.getProperty("java.io.tmpdir"), "d9-state");
        deleteRecursively(dir);
        AgentStateStore file1 = new JsonFileAgentStateStore(dir);
        write(file1, "s1");
        System.out.println("  JsonFile 读回: " + read(file1, "s1"));
        // 关键：新建一个指向同一目录的 store，能读到
        AgentStateStore file2 = new JsonFileAgentStateStore(dir);
        System.out.println("  JsonFile 新建实例后: " + read(file2, "s1")
                + "  ← 数据还在（落盘了）");
        System.out.println("  目录: " + dir.toAbsolutePath());
    }

    /** 演示 (tenantId, agentId, userId, sessionId) 怎么拼进存储的二元组。 */
    private static void slotDemo() {
        List<Slot> slots = List.of(
                new Slot("t-001", "ticket", "alice", "s1"),
                new Slot("t-001", "ticket", "alice", "s2"),   // 同用户不同会话
                new Slot("t-002", "ticket", "alice", "s1"),   // 不同租户同用户同会话
                new Slot("t-001", "order",  "alice", "s1")    // 不同 agent
        );

        System.out.println("  逻辑槽位 → 存储用 key");
        for (Slot s : slots) {
            System.out.printf("    %-40s → user=%s  session=%s%n",
                    s, s.storeUserId(), s.storeSessionId());
        }

        System.out.println("\n  四个槽位互不相同？");
        long distinct = slots.stream()
                .map(s -> s.storeUserId() + "|" + s.storeSessionId())
                .distinct().count();
        System.out.println("    distinct = " + distinct + " / " + slots.size()
                + (distinct == slots.size() ? "  ✅ 全部隔离" : "  ❌ 有碰撞"));
    }

    /** 同一段业务代码，换 store 实现 —— 证明存储是可替换的。 */
    private static void sameCodeDifferentStore() throws Exception {
        for (String kind : new String[]{"memory", "file"}) {
            AgentStateStore store = switch (kind) {
                case "memory" -> new InMemoryAgentStateStore();
                case "file" -> {
                    Path d = Path.of(System.getProperty("java.io.tmpdir"), "d9-switch-" + kind);
                    deleteRecursively(d);
                    yield new JsonFileAgentStateStore(d);
                }
                default -> throw new IllegalArgumentException(kind);
            };
            // ← 这段业务代码完全一样
            write(store, "demo");
            System.out.printf("  %-7s: %s%n", kind, read(store, "demo"));
        }
        System.out.println("  → 业务代码没变，只换了 store 实现");
    }

    private static void write(AgentStateStore store, String sessionId) {
        AgentState st = AgentState.builder().userId("alice").sessionId(sessionId).build();
        st.setSummary("summary-" + sessionId);
        store.save("agent-x", "alice", sessionId, st);
    }

    private static String read(AgentStateStore store, String sessionId) {
        Optional<AgentState> got = store.get("agent-x", "alice", sessionId, AgentState.class);
        return got.map(AgentState::getSummary).orElse("(无)");
    }

    private static void deleteRecursively(Path p) throws Exception {
        if (!Files.exists(p)) return;
        try (var s = Files.walk(p)) {
            s.sorted(Comparator.reverseOrder()).forEach(x -> x.toFile().delete());
        }
    }
}
