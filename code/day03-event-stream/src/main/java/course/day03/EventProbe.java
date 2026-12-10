package course.day03;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentEventType;
import io.agentscope.core.message.UserMessage;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.memory.compaction.CompactionConfig;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 探针：验证 streamEvents 真的会发 TEXT_BLOCK_DELTA（打字机效果的前提）。
 *
 * <p>REPL 里看不出流式效果（管道会缓冲），所以单独用这个统计每种事件出现多少次。
 */
public class EventProbe {

    public static void main(String[] args) {
        String model = System.getenv().getOrDefault("AGENTSCOPE_MODEL", "deepseek:deepseek-chat");
        if (System.getenv("DEEPSEEK_API_KEY") == null) {
            System.err.println("需要 DEEPSEEK_API_KEY");
            System.exit(1);
        }

        HarnessAgent agent = HarnessAgent.builder()
                .name("probe")
                .sysPrompt("回答简洁，一句话。")
                .model(model)
                .workspace(Path.of(".agentscope/workspace"))
                .compaction(CompactionConfig.builder().triggerMessages(30).keepMessages(10).build())
                .build();

        RuntimeContext ctx = RuntimeContext.builder().userId("alice").sessionId("probe").build();

        Map<AgentEventType, Integer> counts = new LinkedHashMap<>();
        List<String> deltas = new ArrayList<>();
        List<Long> timestamps = new ArrayList<>();

        agent.streamEvents(new UserMessage("用一句话说明什么是 ReAct。"), ctx)
                .doOnNext(e -> {
                    counts.merge(e.getType(), 1, Integer::sum);
                    timestamps.add(System.currentTimeMillis());
                })
                .doOnNext(e -> {
                    // 收集文本增量，验证是否真的分多次到达
                    if (e instanceof io.agentscope.core.event.TextBlockDeltaEvent t) {
                        deltas.add(t.getDelta());
                    }
                })
                .blockLast();

        System.out.println("\n=== 事件统计 ===");
        counts.forEach((k, v) -> System.out.printf("  %-28s %d 次%n", k, v));

        System.out.println("\n=== TEXT_BLOCK_DELTA 分析 ===");
        System.out.println("  增量片段数: " + deltas.size());
        if (deltas.size() > 1) {
            System.out.println("  ✅ 确认是流式（多次增量），片段示例:");
            int show = Math.min(5, deltas.size());
            for (int i = 0; i < show; i++) {
                System.out.printf("     [%d] \"%s\"%n", i + 1, deltas.get(i));
            }
            System.out.println("  拼接结果: " + String.join("", deltas));
        } else if (deltas.size() == 1) {
            System.out.println("  ⚠️ 只有 1 个增量片段（模型或网络一次返回了全部）");
            System.out.println("     内容: " + deltas.get(0));
        } else {
            System.out.println("  ❌ 没有收到 TEXT_BLOCK_DELTA");
        }

        // 时间间隔分析：判断是否真的分批到达
        if (timestamps.size() > 2) {
            long total = timestamps.get(timestamps.size() - 1) - timestamps.get(0);
            System.out.println("\n  整条流耗时: " + total + " ms（事件数 " + timestamps.size() + "）");
            System.out.println("  → 如果 delta 很多且耗时 > 100ms，说明确实是流式");
        }
    }
}
