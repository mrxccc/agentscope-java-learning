package course.day07;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ConfirmResult;
import io.agentscope.core.event.RequireUserConfirmEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionRule;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.memory.compaction.CompactionConfig;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Scanner;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Day 7 · W1 项目：完整 CLI 工单 agent
 *
 * <p>把 D1–D6 串起来：
 * <ul>
 *   <li>D1 环境 + 状态落盘（HarnessAgent + compaction）</li>
 *   <li>D2 RuntimeContext 三元组槽位</li>
 *   <li>D3 细粒度事件流 + 打字机</li>
 *   <li>D4 @Tool 三种形态（只读/写/阻塞）</li>
 *   <li>D5 参数注入 + 租户隔离</li>
 *   <li>D6 权限审批（写操作要人批准）</li>
 * </ul>
 *
 * <p>JDK 21 落点：<b>ExecutorService 的自动关闭</b>（JEP 431 的 AutoCloseable）。
 * 见 {@link #parallelDemo}。
 */
public class W1App {

    public static void main(String[] args) {
        if (System.getenv("DEEPSEEK_API_KEY") == null) {
            System.err.println("需要 DEEPSEEK_API_KEY");
            System.exit(1);
        }

        var toolkit = new Toolkit();
        toolkit.registerTool(new ProjectTools());

        // D6 关键：一旦配了 permissionContext，**没显式规则的工具有都会被当成 ASK**。
        // 实测：只配 close_ticket 的 ask，list_tickets 也会弹审批。
        // 所以只读工具必须显式 allow。
        var perm = PermissionContextState.builder()
                // 只读工具：显式放行，不打扰
                .addAllowRule("list_tickets", new PermissionRule(
                        "list_tickets", "", PermissionBehavior.ALLOW, "只读"))
                .addAllowRule("get_ticket", new PermissionRule(
                        "get_ticket", "", PermissionBehavior.ALLOW, "只读"))
                .addAllowRule("now_time", new PermissionRule(
                        "now_time", "", PermissionBehavior.ALLOW, "只读"))
                // 写操作：要审批
                .addAskRule("close_ticket", new PermissionRule(
                        "close_ticket", "", PermissionBehavior.ASK, "关闭工单是写操作"))
                .addAskRule("create_ticket", new PermissionRule(
                        "create_ticket", "", PermissionBehavior.ASK, "新建工单是写操作"))
                .build();

        var agent = HarnessAgent.builder()
                .name("ticket-agent")
                .sysPrompt("""
                        你是工单助手。规则：
                        1. 查工单先调 list_tickets 或 get_ticket，不要凭空回答。
                        2. 用户要关单/建单时，直接调对应工具，不要自己判断能不能做。
                        3. 工具返回什么你就转述什么，不要编造。
                        4. 回答简洁，控制在三句话内。
                        """)
                .model(System.getenv().getOrDefault("AGENTSCOPE_MODEL", "deepseek:deepseek-chat"))
                .toolkit(toolkit)
                .permissionContext(perm)
                .workspace(Path.of(".agentscope/workspace"))
                .compaction(CompactionConfig.builder().triggerMessages(40).keepMessages(15).build())
                .build();

        // D2：三元组槽位
        var ctx = RuntimeContext.builder()
                .userId("alice")
                .sessionId("w1-main")
                .put(ProjectTools.UserContext.class,
                        new ProjectTools.UserContext("alice", "t-001", false))
                .build();

        System.out.println("=".repeat(62));
        System.out.println(" W1 项目 · 工单 Agent");
        System.out.println(" 用户: alice / 租户: t-001 / 角色: 普通用户");
        System.out.println("=".repeat(62));
        System.out.println("/events  开关事件详情    /parallel  跑并发演示    /exit  退出\n");

        var scanner = new Scanner(System.in);
        boolean verbose = false;

        while (true) {
            System.out.print("你> ");
            System.out.flush();
            if (!scanner.hasNextLine()) break;
            String line = scanner.nextLine().trim();
            if (line.isEmpty()) continue;
            if ("/exit".equalsIgnoreCase(line)) break;
            if ("/events".equalsIgnoreCase(line)) {
                verbose = !verbose;
                System.out.println("  [事件详情 " + (verbose ? "开" : "关") + "]");
                continue;
            }
            if ("/parallel".equalsIgnoreCase(line)) {
                parallelDemo(agent);
                continue;
            }

            System.out.print("AI> ");
            handle(agent, ctx, line, verbose);
            System.out.println();
        }

        System.out.println("\n再见。");
    }

    /**
     * 跑一轮对话：先试一次，若触发审批就走三拍闭环。
     */
    private static void handle(HarnessAgent agent, RuntimeContext ctx, String input, boolean verbose) {
        // 第一拍：跑，收集事件
        List<AgentEvent> events = agent.streamEvents(new UserMessage(input), ctx)
                .doOnNext(e -> render(e, verbose))
                .collectList()
                .block();

        if (events == null) return;

        List<ToolUseBlock> pending = new ArrayList<>();
        String replyId = null;
        for (AgentEvent e : events) {
            if (e instanceof RequireUserConfirmEvent r) {
                replyId = r.getReplyId();
                pending.addAll(r.getToolCalls());
            }
        }
        if (pending.isEmpty()) return;

        // 第二拍：人工决策
        System.out.println("\n" + "-".repeat(50));
        System.out.println("[需要审批] " + pending.size() + " 个调用：");
        for (ToolUseBlock t : pending) {
            System.out.println("  " + t.getName() + " " + t.getInput());
        }
        System.out.print("批准吗？(y/n) > ");
        System.out.flush();

        var sc = new Scanner(System.in);
        String ans = sc.hasNextLine() ? sc.nextLine().trim() : "n";
        boolean ok = ans.equalsIgnoreCase("y");

        List<ConfirmResult> results = new ArrayList<>();
        for (ToolUseBlock t : pending) {
            results.add(new ConfirmResult(ok, t, List.of()));
        }

        // 第三拍：回填恢复（两个 metadata key 都要）
        System.out.println("\n[决策] " + (ok ? "批准" : "拒绝"));
        System.out.print("AI> ");
        var resume = UserMessage.builder()
                .metadata(Map.of(
                        Msg.METADATA_CONFIRM_RESULTS, results,
                        Msg.METADATA_CONFIRM_REQUEST_REPLY_ID, replyId))
                .build();
        agent.streamEvents(List.of(resume), ctx)
                .doOnNext(e -> render(e, verbose))
                .blockLast();
    }

    /** D3：细粒度事件渲染 + JDK 21 switch 模式匹配。 */
    private static void render(AgentEvent e, boolean verbose) {
        switch (e) {
            case TextBlockDeltaEvent t -> System.out.print(t.getDelta());
            case ToolCallStartEvent t -> System.out.print("\n  ⟨" + t.getToolCallName() + "⟩\n  ");
            case RequireUserConfirmEvent r -> System.out.print("\n  ⚠️ 需要审批");
            default -> { if (verbose) System.out.print("[" + e.getType() + "]"); }
        }
    }

    /**
     * JDK 21 落点：ExecutorService 自动关闭 + 虚拟线程。
     *
     * <p>{@code Executors.newVirtualThreadPerTaskExecutor()} 返回的 executor
     * 实现了 {@link AutoCloseable}（JDK 19+）。所以可以放进 try-with-resources：
     *
     * <pre>
     * try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
     *     ...
     * }   // ← 自动 shutdown + 等所有任务结束
     * </pre>
     *
     * <p>对比 JDK 17 的写法：
     * <pre>
     * ExecutorService pool = Executors.newFixedThreadPool(n);
     * try { ... } finally {
     *     pool.shutdown();
     *     if (!pool.awaitTermination(10, SECONDS)) pool.shutdownNow();  // 忘写就泄漏
     * }
     * </pre>
     */
    private static void parallelDemo(HarnessAgent agent) {
        System.out.println("\n[并发演示] 3 个用户同时提问，虚拟线程并发\n");

        record Person(String user, String tenant, String question) {}
        List<Person> people = List.of(
                new Person("alice", "t-001", "我有哪些工单？"),
                new Person("bob", "t-001", "我有哪些工单？"),
                new Person("carol", "t-002", "我有哪些工单？")
        );

        long start = System.currentTimeMillis();

        // try-with-resources：退出时自动 close（= shutdown + await）
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Person p : people) {
                pool.submit(() -> {
                    var c = RuntimeContext.builder()
                            .userId(p.user())
                            .sessionId("w1-" + p.user())
                            .put(ProjectTools.UserContext.class,
                                    new ProjectTools.UserContext(p.user(), p.tenant(), false))
                            .build();
                    StringBuilder sb = new StringBuilder();
                    agent.streamEvents(new UserMessage(p.question()), c)
                            .doOnNext(e -> {
                                if (e instanceof TextBlockDeltaEvent t) sb.append(t.getDelta());
                            })
                            .blockLast();
                    System.out.printf("%n[%s @ %s] %s%n", p.user(), p.tenant(),
                            sb.toString().replace("\n", " "));
                });
            }
        }   // ← 自动关闭，等所有任务完成

        System.out.printf("%n[并发演示结束] 总耗时 %d ms%n", System.currentTimeMillis() - start);
        System.out.println("注意：没有手动 shutdown()，try-with-resources 自动收尾。");
    }
}
