package course.day03;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AllToolsDeniedEvent;
import io.agentscope.core.event.ExceedMaxItersEvent;
import io.agentscope.core.event.RequireUserConfirmEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ThinkingBlockDeltaEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.event.ToolResultTextDeltaEvent;
import io.agentscope.core.message.UserMessage;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.memory.compaction.CompactionConfig;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.Path;

/**
 * Day 3 · 流式 REPL（switch 类型模式匹配版）
 *
 * <p>今天的两个教学点：
 * <ol>
 *   <li><b>细粒度事件流</b>：用 {@code streamEvents()} 拿 {@code Flux<AgentEvent>}，
 *       而不是 D2 讲的 {@code stream()}（那是 6 种粗粒度 EventType）。</li>
 *   <li><b>JDK 21 switch 类型模式匹配</b>（JEP 441）：直接按<b>事件类型</b>分发，
 *       不再需要先看 type 再强转。</li>
 * </ol>
 *
 * <h3>JDK 17 的写法 vs JDK 21 的写法</h3>
 * <pre>
 * // JDK 17：先判 type，再强转，两个地方要同步维护
 * if (e.getType() == AgentEventType.TEXT_BLOCK_DELTA) {
 *     String d = ((TextBlockDeltaEvent) e).getDelta();
 * }
 *
 * // JDK 21：一步到位，还带守卫条件
 * switch (e) {
 *     case TextBlockDeltaEvent t -> print(t.getDelta());
 *     case ToolCallStartEvent t when t.getToolCallName() != null -> ...
 *     default -> {}
 * }
 * </pre>
 */
public class StreamingRepl {

    public static void main(String[] args) throws Exception {
        String model = System.getenv().getOrDefault("AGENTSCOPE_MODEL", "deepseek:deepseek-chat");
        String key = System.getenv("DEEPSEEK_API_KEY");
        if (key == null || key.isBlank()) {
            System.err.println("需要 DEEPSEEK_API_KEY。没 key 先跑 EventTypesDemo（纯本地，不需要 key）。");
            System.exit(1);
        }

        HarnessAgent agent = HarnessAgent.builder()
                .name("repl-agent")
                .sysPrompt("你是一个简洁的助手。回答控制在三句话内。")
                .model(model)
                .workspace(Path.of(".agentscope/workspace"))
                .compaction(CompactionConfig.builder().triggerMessages(30).keepMessages(10).build())
                .build();

        RuntimeContext ctx = RuntimeContext.builder()
                .userId("alice")
                .sessionId("d3-repl")
                .build();

        System.out.println("=== D3 流式 REPL ===");
        System.out.println("模型: " + model);
        System.out.println("命令: /events 开关事件详情   /exit 退出\n");

        boolean verbose = false;
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));

        while (true) {
            System.out.print("\n你> ");
            System.out.flush();
            String line = in.readLine();
            if (line == null) break;
            line = line.trim();
            if (line.isEmpty()) continue;
            if ("/exit".equalsIgnoreCase(line)) break;
            if ("/events".equalsIgnoreCase(line)) {
                verbose = !verbose;
                System.out.println("  [事件详情 " + (verbose ? "开" : "关") + "]");
                continue;
            }

            final boolean showAll = verbose;
            System.out.print("AI> ");
            System.out.flush();

            try {
                agent.streamEvents(new UserMessage(line), ctx)
                        .doOnNext(e -> render(e, showAll))
                        .blockLast();
            } catch (Exception ex) {
                System.out.println("\n  [错误] " + ex.getClass().getSimpleName() + ": " + ex.getMessage());
            }
            System.out.println();
        }

        System.out.println("\n再见。");
    }

    /**
     * 核心方法：用 switch 类型模式匹配渲染事件。
     *
     * <p>注意这里 switch 的目标是 {@code AgentEvent} 的<b>运行时类型</b>，
     * 不是 {@code e.getType()} 这个枚举值。这是 JEP 441 的能力。
     */
    private static void render(AgentEvent e, boolean verbose) {
        switch (e) {
            // ---- 打字机核心：文本增量直接输出，不换行 ----
            case TextBlockDeltaEvent t -> System.out.print(t.getDelta());

            // ---- 思考链增量（reasoning 模型才有内容）----
            case ThinkingBlockDeltaEvent t -> {
                if (verbose) System.out.print(dim("⟨" + t.getDelta() + "⟩"));
            }

            // ---- 工具调用 ----
            case ToolCallStartEvent t -> System.out.print(
                    "\n  " + dim("[调用工具] " + t.getToolCallName()));

            case ToolResultTextDeltaEvent t -> {
                if (verbose) System.out.print(dim(t.getDelta()));
            }

            // ---- HITL（D6 会深入）----
            case RequireUserConfirmEvent ev -> System.out.print(
                    "\n  " + warn("[需要人工确认] " + ev.getClass().getSimpleName() + "（D6 详讲）"));

            case AllToolsDeniedEvent ev -> System.out.print(
                    "\n  " + warn("[所有工具被拒绝]"));

            case ExceedMaxItersEvent ev -> System.out.print(
                    "\n  " + warn("[超过最大迭代次数]"));

            // ---- 其他事件：只在详细模式显示类型名 ----
            default -> {
                if (verbose) {
                    System.out.print(dim("[" + e.getType() + "]"));
                }
            }
        }
    }

    private static String dim(String s) {
        return "\u001B[2m" + s + "\u001B[0m";
    }

    private static String warn(String s) {
        return "\u001B[33m" + s + "\u001B[0m";
    }
}
