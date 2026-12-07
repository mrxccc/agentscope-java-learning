package course.day01;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.UserMessage;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.memory.compaction.CompactionConfig;

import java.nio.file.Paths;

/**
 * Day 1 · 第一个能跑通的 HarnessAgent。
 *
 * <p>跑通标准：
 * <ol>
 *   <li>第二轮能答出"你叫天宇，要准备 ReAct 分享"</li>
 *   <li>项目下出现 .agentscope/workspace/</li>
 *   <li>~/.agentscope/state/note-taker/alice/demo-session/agent_state.json 存在</li>
 * </ol>
 *
 * <p>硬核验收：注释掉第一轮 call，重跑，第二轮仍然答对 → 状态真的落盘了。
 */
public class FirstAgent {

    public static void main(String[] args) {
        String model = System.getenv().getOrDefault("AGENTSCOPE_MODEL", "deepseek:deepseek-chat");
        System.out.println("使用模型: " + model);

        HarnessAgent agent = HarnessAgent.builder()
                .name("note-taker")
                .sysPrompt("你是一个帮助用户做笔记的助手。回答简洁。")
                .model(model)                                   // 换厂商只改这一行
                .workspace(Paths.get(".agentscope/workspace"))   // agent 的"内容"放这里
                .compaction(CompactionConfig.builder()           // 上下文有界：30 条触发，留 10 条
                        .triggerMessages(30)
                        .keepMessages(10)
                        .build())
                .build();

        // 同一个 (userId, sessionId) = 同一个状态槽位 = 同一段记忆
        RuntimeContext ctx = RuntimeContext.builder()
                .sessionId("demo-session")
                .userId("alice")
                .build();

        System.out.println("\n=== 第一轮 ===");
        agent.call(new UserMessage("我叫天宇，今天准备一个关于 ReAct 的技术分享。"), ctx)
                .doOnNext(msg -> System.out.println(msg.getTextContent()))
                .block();

        System.out.println("\n=== 第二轮 ===");
        agent.call(new UserMessage("我叫什么？我今天要干什么？"), ctx)
                .doOnNext(msg -> System.out.println(msg.getTextContent()))
                .block();

        System.out.println("\n=== 跑完了，去检查这两处 ===");
        System.out.println("工作区: " + Paths.get(".agentscope/workspace").toAbsolutePath());
        System.out.println("状  态: " + Paths.get(System.getProperty("user.home"), ".agentscope", "state", "note-taker"));
    }
}
