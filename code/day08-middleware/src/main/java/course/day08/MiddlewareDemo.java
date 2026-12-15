package course.day08;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.memory.compaction.CompactionConfig;

import java.nio.file.Path;

/** Day 8 主程序：挂上 AuditMiddleware，观察五个钩子的触发。 */
public class MiddlewareDemo {

    public static class EchoTools {
        @Tool(name = "echo", description = "原样返回输入文本。用于测试工具调用。",
              readOnly = true, concurrencySafe = true)
        public String echo(@ToolParam(name = "text", description = "要回显的文本") String text) {
            return "echo: " + text;
        }
    }

    public static void main(String[] args) {
        if (System.getenv("DEEPSEEK_API_KEY") == null) {
            System.err.println("需要 DEEPSEEK_API_KEY");
            System.exit(1);
        }

        var toolkit = new Toolkit();
        toolkit.registerTool(new EchoTools());

        var audit = new AuditMiddleware();

        var agent = HarnessAgent.builder()
                .name("mw-agent")
                .sysPrompt("你是简洁的助手，一句话回答。")
                .model(System.getenv().getOrDefault("AGENTSCOPE_MODEL", "deepseek:deepseek-chat"))
                .toolkit(toolkit)
                .middleware(audit)                      // ← 挂中间件
                .workspace(Path.of(".agentscope/workspace"))
                .compaction(CompactionConfig.builder().triggerMessages(40).keepMessages(15).build())
                .build();

        var ctx = RuntimeContext.builder().userId("alice").sessionId("d8").build();

        // 第一轮：不调工具 → onModelCall 1 次，onActing 0 次
        System.out.println("\n===== 第一轮：不需要工具 =====");
        run(agent, ctx, "用一句话说明什么是中间件。");

        // 第二轮：要求调工具 → onModelCall 2 次，onActing 1 次
        System.out.println("\n===== 第二轮：需要工具 =====");
        run(agent, ctx, "请用 echo 工具回显 'hello'，然后告诉我结果。");

        System.out.printf("%n===== 统计 =====%n");
        System.out.println("  onModelCall 触发: " + audit.modelCallCount() + " 次");
        System.out.println("  onActing    触发: " + audit.actingCount() + " 次");
        System.out.println("""
                
                关键观察：
                  · onAgent        每轮 1 次（最外层）
                  · onModelCall    每轮至少 1 次，有工具调用时会变 2 次
                  · onActing       只有真调工具才触发
                  · onSystemPrompt 每次 call 都会重算（所以改了立刻生效）
                """);
    }

    private static void run(HarnessAgent agent, RuntimeContext ctx, String q) {
        System.out.println("你> " + q);
        System.out.print("AI> ");
        agent.streamEvents(new UserMessage(q), ctx)
                .doOnNext(e -> {
                    if (e instanceof TextBlockDeltaEvent t) System.out.print(t.getDelta());
                })
                .blockLast();
        System.out.println();
    }
}
