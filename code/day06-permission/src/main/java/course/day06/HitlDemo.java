package course.day06;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ConfirmResult;
import io.agentscope.core.event.RequireUserConfirmEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionRule;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.memory.compaction.CompactionConfig;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Scanner;

/**
 * Day 6 · HITL 三拍闭环
 *
 * <p>三拍：
 * <ol>
 *   <li><b>暂停</b>：收到 {@code RequireUserConfirmEvent}，里面有 replyId 和待确认的 toolCalls</li>
 *   <li><b>决策</b>：构造 {@code ConfirmResult}（confirmed + toolCall + 可选规则）</li>
 *   <li><b>恢复</b>：把结果放进 metadata 再 call 一次</li>
 * </ol>
 */
public class HitlDemo {

    /** 一个危险工具：删除文件。故意做得很危险，好触发审批。 */
    public static class FileTools {
        @Tool(name = "delete_file",
              description = "删除指定文件。这是危险操作。",
              readOnly = false,
              concurrencySafe = false)
        public String deleteFile(
                @ToolParam(name = "path", description = "要删除的文件路径")
                String path) {
            return "✅ 已删除（模拟）: " + path;
        }
    }

    public static void main(String[] args) {
        if (System.getenv("DEEPSEEK_API_KEY") == null) {
            System.err.println("需要 DEEPSEEK_API_KEY");
            System.exit(1);
        }

        var toolkit = new Toolkit();
        toolkit.registerTool(new FileTools());

        // ⚠️ 关键：默认不会触发审批！必须显式配置 ask 规则。
        // 我实测过：不配这条，delete_file 会直接执行（REQUIRE_USER_CONFIRM = 0）。
        var permState = io.agentscope.core.permission.PermissionContextState.builder()
                .addAskRule("delete_file", new PermissionRule(
                        "delete_file", "", PermissionBehavior.ASK, "危险操作需要人工确认"))
                .build();

        var agent = HarnessAgent.builder()
                .name("file-agent")
                .sysPrompt("""
                        你是文件助手。规则：
                        1. 用户要求删除文件时，必须调用 delete_file 工具，不要自己判断能不能删。
                        2. 工具会返回结果，你如实转述给用户。
                        不要说"我不能执行"这类话，直接调工具。
                        """)
                .model(System.getenv().getOrDefault("AGENTSCOPE_MODEL", "deepseek:deepseek-chat"))
                .toolkit(toolkit)
                .permissionContext(permState)          // ← 挂上权限规则
                .workspace(Path.of(".agentscope/workspace"))
                .compaction(CompactionConfig.builder().triggerMessages(40).keepMessages(15).build())
                .build();

        var ctx = RuntimeContext.builder().userId("alice").sessionId("d6-hitl").build();
        var scanner = new Scanner(System.in);

        System.out.println("=== D6 · HITL 审批演示 ===");
        System.out.println("问一个需要删文件的问题，看会不会停下来要你审批\n");

        String q = "帮我把 /tmp/test.txt 删掉。";
        System.out.println("你> " + q);

        // ---------- 第一拍：跑，可能收到 RequireUserConfirm ----------
        List<ToolUseBlock> pending = new ArrayList<>();
        String replyId = null;

        System.out.print("AI> ");
        var events = agent.streamEvents(new UserMessage(q), ctx)
                .doOnNext(e -> render(e, pending, new StringBuilder()))
                .collectList()
                .block();

        // 从事件里找 require confirm
        if (events != null) {
            for (AgentEvent e : events) {
                if (e instanceof RequireUserConfirmEvent r) {
                    replyId = r.getReplyId();
                    pending.addAll(r.getToolCalls());
                }
            }
        }

        System.out.println();
        if (pending.isEmpty()) {
            System.out.println("\n[没有触发审批] 工具可能被直接执行了，或者模型没调工具。");
            return;
        }

        // ---------- 第二拍：人工决策 ----------
        System.out.println("\n" + "=".repeat(60));
        System.out.println("[需要审批] 共 " + pending.size() + " 个待确认调用：");
        for (ToolUseBlock t : pending) {
            System.out.printf("  工具: %s%n  参数: %s%n", t.getName(), t.getInput());
        }
        System.out.print("\n批准吗？(y/n) > ");
        System.out.flush();
        String answer = scanner.hasNextLine() ? scanner.nextLine().trim() : "n";
        boolean confirmed = answer.equalsIgnoreCase("y");

        List<ConfirmResult> results = new ArrayList<>();
        for (ToolUseBlock t : pending) {
            results.add(new ConfirmResult(confirmed, t, List.<PermissionRule>of()));
        }

        // ---------- 第三拍：回填并恢复 ----------
        System.out.println("\n[决策] " + (confirmed ? "批准" : "拒绝") + "，正在继续…\n");
        var resumeMsg = UserMessage.builder()
                .metadata(Map.of(
                        io.agentscope.core.message.Msg.METADATA_CONFIRM_RESULTS, results,
                        io.agentscope.core.message.Msg.METADATA_CONFIRM_REQUEST_REPLY_ID, replyId))
                .build();

        System.out.print("AI> ");
        agent.streamEvents(List.of(resumeMsg), ctx)
                .doOnNext(e -> render(e, null, null))
                .blockLast();
        System.out.println();
    }

    private static void render(AgentEvent e, List<ToolUseBlock> pending, StringBuilder sb) {
        switch (e) {
            case TextBlockDeltaEvent t -> System.out.print(t.getDelta());
            case ToolCallStartEvent t -> System.out.print("\n  ⟨" + t.getToolCallName() + "⟩\n  ");
            case RequireUserConfirmEvent r -> System.out.print("\n  ⚠️ 需要审批（" + r.getToolCalls().size() + " 个调用）");
            default -> { }
        }
    }
}
