package course.day02;

import io.agentscope.core.agent.Event;
import io.agentscope.core.agent.EventType;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.agent.StreamOptions;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.UserMessage;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.memory.compaction.CompactionConfig;

import java.nio.file.Path;
import java.util.List;

/**
 * Day 2 附加实验：三个动词 call / stream / observe 到底差在哪。
 *
 * <p>需要 API key（会真的调模型）。没 key 就跑 {@link ContextVsState}。
 *
 * <p>⚠️ 重要发现：2.0.5 里流式方法叫 {@code stream(...)}，不是指南写的 {@code streamEvents(...)}。
 * 事件类型也只有 6 个：REASONING / TOOL_RESULT / HINT / AGENT_RESULT / SUMMARY / ALL，
 * 不是指南说的「32 种事件」。
 */
public class ThreeVerbs {

    public static void main(String[] args) {
        String model = System.getenv().getOrDefault("AGENTSCOPE_MODEL", "deepseek:deepseek-chat");
        String key = System.getenv("DEEPSEEK_API_KEY");
        if (key == null || key.isBlank()) {
            System.err.println("需要 DEEPSEEK_API_KEY。没有 key 就跑 ContextVsState（纯本地断言）。");
            System.exit(1);
        }

        HarnessAgent agent = HarnessAgent.builder()
                .name("verbs-demo")
                .sysPrompt("回答简洁，一句话。")
                .model(model)
                .workspace(Path.of(".agentscope/workspace"))
                .compaction(CompactionConfig.builder().triggerMessages(30).keepMessages(10).build())
                .build();

        RuntimeContext ctx = RuntimeContext.builder().userId("alice").sessionId("verbs").build();

        // ---------- 动词 1：call —— 只关心最终结果 ----------
        System.out.println("\n=== 动词 1: call（跑完整个循环，只要最终回复）===");
        Msg reply = agent.call(new UserMessage("用一句话说明什么是 ReAct。"), ctx).block();
        System.out.println("最终回复: " + (reply == null ? "(null)" : reply.getTextContent()));

        // ---------- 动词 2：stream —— 逐事件流出 ----------
        System.out.println("\n=== 动词 2: stream（逐事件流出，有 UI 就该用它）===");
        // 只订阅 REASONING 和 AGENT_RESULT，减少噪音
        StreamOptions opts = StreamOptions.builder()
                .eventTypes(EventType.REASONING, EventType.AGENT_RESULT)
                .incremental(true)
                .build();

        List<Event> events = agent.stream(List.of(new UserMessage("数到三。")), opts)
                .doOnNext(e -> System.out.printf("  [%s] isLast=%s %s%n",
                        e.getType(), e.isLast(), preview(e.getMessage())))
                .collectList()
                .block();

        System.out.printf("  共收到 %d 个事件%n", events == null ? 0 : events.size());
        // 2.0.5 实际只有这 6 个 EventType
        System.out.println("  注意：EventType 只有 " + EventType.values().length + " 个值 —— "
                + java.util.Arrays.toString(EventType.values()));

        // ---------- 动词 3：observe —— 只写上下文，不触发推理 ----------
        System.out.println("\n=== 动词 3: observe（只写入上下文，不触发推理）===");
        String before = agent.call(new UserMessage("我刚才让你数到几？"), ctx)
                .map(Msg::getTextContent).block();
        System.out.println("  observe 前问'数到几': " + before);

        // observe：把一条消息塞进上下文，模型没被调用
        agent.observe(new UserMessage("记住：我刚才说的是数到 99。")).block();

        String after = agent.call(new UserMessage("现在我说数到几？"), ctx)
                .map(Msg::getTextContent).block();
        System.out.println("  observe 后问'数到几': " + after);
        System.out.println("  → observe 让 agent「看到了」这条消息，但没让它当场回应。多 agent 互相观察就靠它。");
    }

    private static String preview(Msg msg) {
        if (msg == null) return "(null)";
        String t = msg.getTextContent();
        if (t == null) return "(no text)";
        t = t.replace("\n", " ");
        return t.length() > 60 ? t.substring(0, 60) + "..." : t;
    }
}
