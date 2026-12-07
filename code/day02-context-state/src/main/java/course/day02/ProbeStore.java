package course.day02;

import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.JsonFileAgentStateStore;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

/** 一次性探针：摸清 JsonFileAgentStateStore 的目录结构与 listSessionIds 语义。 */
public class ProbeStore {
    public static void main(String[] args) throws Exception {
        Path root = Path.of(System.getProperty("java.io.tmpdir"), "agentscope-probe");
        if (Files.exists(root)) {
            try (var s = Files.walk(root)) {
                s.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        var store = new JsonFileAgentStateStore(root);

        AgentState st = AgentState.builder().sessionId("sess-1").userId("alice").build();
        st.setSummary("probe");
        store.save("agent-A", "alice", "sess-1", st);

        System.out.println("=== 落盘结构 ===");
        try (var s = Files.walk(root)) {
            s.forEach(p -> System.out.println("  " + root.relativize(p)));
        }

        System.out.println("\n=== listSessionIds 各种参数 ===");
        for (String arg : new String[]{"alice", "agent-A", "agent-A/alice", "agent-A\\alice"}) {
            try {
                System.out.println("  listSessionIds(\"" + arg + "\") = " + store.listSessionIds(arg));
            } catch (Exception e) {
                System.out.println("  listSessionIds(\"" + arg + "\") 异常: " + e);
            }
        }

        System.out.println("\n=== exists / get ===");
        System.out.println("  exists(agent-A, alice) = " + store.exists("agent-A", "alice"));
        System.out.println("  get(agent-A, alice, sess-1).isPresent = "
                + store.get("agent-A", "alice", "sess-1", AgentState.class).isPresent());
    }
}
