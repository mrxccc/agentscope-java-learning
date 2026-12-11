package course.day04;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.memory.compaction.CompactionConfig;

import java.nio.file.Path;
import java.util.List;

/**
 * Day 4 主程序：注册工具让模型调用。
 *
 * <p>跑法：
 * <pre>
 * mvn -q exec:java "-Dexec.mainClass=course.day04.ToolAgent"
 * </pre>
 *
 * <p>不需要 key 的模式（只看工具注册成功、schema 正确）：
 * <pre>
 * mvn -q exec:java "-Dexec.mainClass=course.day04.ToolAgent" "-Dexec.args=--dry-run"
 * </pre>
 */
public class ToolAgent {

    public static void main(String[] args) {
        boolean dryRun = args.length > 0 && "--dry-run".equals(args[0]);

        // ---------- 1. 注册工具 ----------
        Toolkit toolkit = new Toolkit();
        DemoTools demoTools = new DemoTools();
        toolkit.registerTool(demoTools);
        System.out.println("[注册] 已注册 DemoTools 中的 3 个工具");

        if (dryRun) {
            System.out.println("\n[dry-run] 不调模型。工具注册成功即通过。");
            System.out.println("已注册工具（从 DB 视角确认数据在）:");
            demoTools.snapshot().forEach((k, v) -> System.out.println("  " + v));
            return;
        }

        String key = System.getenv("DEEPSEEK_API_KEY");
        if (key == null || key.isBlank()) {
            System.err.println("需要 DEEPSEEK_API_KEY");
            System.exit(1);
        }

        // ---------- 2. 建 agent，挂 toolkit ----------
        String model = System.getenv().getOrDefault("AGENTSCOPE_MODEL", "deepseek:deepseek-chat");
        HarnessAgent agent = HarnessAgent.builder()
                .name("order-agent")
                .sysPrompt("""
                        你是订单助手。可以用工具查订单、取消订单、查时间。
                        需要数据时先调工具，不要凭空猜测。
                        回答简洁。
                        """)
                .model(model)
                .toolkit(toolkit)
                .workspace(Path.of(".agentscope/workspace"))
                .compaction(CompactionConfig.builder().triggerMessages(40).keepMessages(15).build())
                .build();

        RuntimeContext ctx = RuntimeContext.builder()
                .userId("alice")
                .sessionId("d4-tools")
                .build();

        // ---------- 3. 三轮对话，看模型会不会真的调工具 ----------
        List<String> questions = List.of(
                "SO-2024-001 这个订单什么状态？",
                "帮我把 SO-2024-002 取消掉。",
                "现在几点了？"
        );

        for (int i = 0; i < questions.size(); i++) {
            String q = questions.get(i);
            System.out.println("\n" + "=".repeat(60));
            System.out.printf("[第 %d 轮] 你> %s%n", i + 1, q);
            System.out.print("AI> ");

            agent.streamEvents(new UserMessage(q), ctx)
                    .doOnNext(ToolAgent::render)
                    .blockLast();
            System.out.println();
        }

        System.out.println("\n" + "=".repeat(60));
        System.out.println("[最终数据状态]");
        demoTools.snapshot().forEach((k, v) -> System.out.println("  " + v));
    }

    /** 打印文本增量 + 工具调用名。 */
    private static void render(AgentEvent e) {
        switch (e) {
            case TextBlockDeltaEvent t -> System.out.print(t.getDelta());
            case ToolCallStartEvent t -> System.out.print("\n  ⟨调用工具: " + t.getToolCallName() + "⟩\n  ");
            default -> { }
        }
    }
}
