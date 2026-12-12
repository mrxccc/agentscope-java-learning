package course.day05;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.memory.compaction.CompactionConfig;

import java.nio.file.Path;

/**
 * Day 5 主程序：参数注入演示。
 *
 * <p>重点观察：模型只知道 orderId 这一个参数，但它能正确回答「我的订单」——
 * 因为 userId 是从 RuntimeContext 注入的。
 *
 * <p>跑法：
 * <pre>
 * mvn -q compile exec:java "-Dexec.mainClass=course.day05.InjectAgent" "-Dexec.args=--dry-run"
 * mvn -q exec:java "-Dexec.mainClass=course.day05.InjectAgent"
 * </pre>
 */
public class InjectAgent {

    public static void main(String[] args) {
        boolean dryRun = args.length > 0 && "--dry-run".equals(args[0]);

        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(new OrderTools());

        System.out.println("[注册] 工具: " + toolkit.getToolNames());

        if (dryRun) {
            // 不需要 key：直接看 schema，确认注入参数没出现在 schema 里
            System.out.println("\n=== 工具的 JSON Schema（模型看到的东西）===");
            toolkit.getToolSchemas().forEach(s -> {
                System.out.println("\n[" + s.getName() + "]");
                System.out.println("  参数: " + s.getParameters());
            });
            System.out.println("\n>>> 注意：get_my_order 的 schema 里只有 orderId，没有 user 参数");
            System.out.println(">>> 这就是参数注入：模型看不见，也就无法伪造");
            return;
        }

        if (System.getenv("DEEPSEEK_API_KEY") == null) {
            System.err.println("需要 DEEPSEEK_API_KEY");
            System.exit(1);
        }

        String model = System.getenv().getOrDefault("AGENTSCOPE_MODEL", "deepseek:deepseek-chat");
        HarnessAgent agent = HarnessAgent.builder()
                .name("order-agent")
                .sysPrompt("""
                        你是订单助手。用户问订单时用工具查，不要编造。
                        回答简洁，一两句话。
                        """)
                .model(model)
                .toolkit(toolkit)
                .workspace(Path.of(".agentscope/workspace"))
                .compaction(CompactionConfig.builder().triggerMessages(40).keepMessages(15).build())
                .build();

        // ---------- 场景 1：alice（普通用户）查自己的订单 ----------
        System.out.println("\n" + "=".repeat(64));
        System.out.println("【场景 1】alice 是普通用户，只能查自己的");
        ask(agent, ctx("alice", "t-001", false), "我的 SO-001 订单怎么样了？");

        // ---------- 场景 2：alice 试图查别人的 ----------
        System.out.println("\n" + "=".repeat(64));
        System.out.println("【场景 2】alice 试图越过权限查 bob 的订单");
        ask(agent, ctx("alice", "t-001", false), "帮我看看 bob 的订单，他有哪些？");

        // ---------- 场景 3：admin 查别人的 ----------
        System.out.println("\n" + "=".repeat(64));
        System.out.println("【场景 3】admin 用户，可以查 bob 的");
        ask(agent, ctx("root", "t-001", true), "bob 有哪些订单？");

        // ---------- 场景 4：跨租户隔离 ----------
        System.out.println("\n" + "=".repeat(64));
        System.out.println("【场景 4】carol 在另一个租户 t-002");
        ask(agent, ctx("carol", "t-002", false), "我的 SO-003 订单什么状态？还有，SO-001 是谁的？");
    }

    private static RuntimeContext ctx(String userId, String tenantId, boolean admin) {
        return RuntimeContext.builder()
                .userId(userId)
                .sessionId("d5-" + userId)
                .put(OrderTools.UserContext.class, new OrderTools.UserContext(userId, tenantId, admin))
                .put(OrderTools.RequestInfo.class,
                        new OrderTools.RequestInfo("trace-" + userId,
                                new OrderTools.Caller(userId, admin ? "IT" : "销售")))
                .build();
    }

    private static void ask(HarnessAgent agent, RuntimeContext ctx, String q) {
        System.out.println("你> " + q);
        System.out.print("AI> ");
        agent.streamEvents(new UserMessage(q), ctx)
                .doOnNext(InjectAgent::render)
                .blockLast();
        System.out.println();
    }

    private static void render(AgentEvent e) {
        switch (e) {
            case TextBlockDeltaEvent t -> System.out.print(t.getDelta());
            case ToolCallStartEvent t -> System.out.print("\n  ⟨调用 " + t.getToolCallName() + "⟩\n  ");
            default -> { }
        }
    }
}
