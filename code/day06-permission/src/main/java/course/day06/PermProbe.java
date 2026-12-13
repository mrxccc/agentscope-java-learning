package course.day06;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEventType;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.tool.*;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.memory.compaction.CompactionConfig;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** 探针：看默认配置下危险工具的事件序列。 */
public class PermProbe {
    public static class T {
        @Tool(name = "delete_file", description = "删除指定文件。危险操作。", readOnly = false, concurrencySafe = false)
        public String deleteFile(@ToolParam(name = "path", description = "文件路径") String path) {
            return "✅ 已删除: " + path;
        }
    }

    public static void main(String[] args) {
        if (System.getenv("DEEPSEEK_API_KEY") == null) { System.exit(1); }
        var tk = new Toolkit();
        tk.registerTool(new T());
        var agent = HarnessAgent.builder()
                .name("p").sysPrompt("你是文件助手。用户让删文件就调 delete_file。")
                .model(System.getenv().getOrDefault("AGENTSCOPE_MODEL", "deepseek:deepseek-chat"))
                .toolkit(tk).workspace(Path.of(".agentscope/workspace"))
                .compaction(CompactionConfig.builder().triggerMessages(40).keepMessages(15).build())
                .build();
        var ctx = RuntimeContext.builder().userId("alice").sessionId("probe").build();

        Map<AgentEventType, Integer> counts = new LinkedHashMap<>();
        agent.streamEvents(new UserMessage("删掉 /tmp/test.txt"), ctx)
                .doOnNext(e -> {
                    counts.merge(e.getType(), 1, Integer::sum);
                    System.out.println("  [" + e.getType() + "] " + e.getClass().getSimpleName());
                })
                .blockLast();

        System.out.println("\n=== 事件统计 ===");
        counts.forEach((k, v) -> System.out.printf("  %-28s %d%n", k, v));
        System.out.println("\nTOOL_CALL_START = " + counts.getOrDefault(AgentEventType.TOOL_CALL_START, 0));
        System.out.println("REQUIRE_USER_CONFIRM = " + counts.getOrDefault(AgentEventType.REQUIRE_USER_CONFIRM, 0));
        System.out.println("ALL_TOOLS_DENIED = " + counts.getOrDefault(AgentEventType.ALL_TOOLS_DENIED, 0));
    }
}
