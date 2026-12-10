package course.day03;

import io.agentscope.core.agent.EventType;
import io.agentscope.core.event.AgentEventType;

import java.util.Arrays;

/**
 * Day 3 · 两套事件系统对比（不需要 API key）。
 *
 * <p>这是今天最重要的一课，也是我 D2 判断错了的地方：
 * AgentScope 2.0.5 里有<b>两套</b>事件体系，不是一套。
 *
 * <table border="1">
 *   <tr><th></th><th>细粒度</th><th>粗粒度</th></tr>
 *   <tr><td>方法</td><td>{@code streamEvents()}</td><td>{@code stream(msgs, opts)}</td></tr>
 *   <tr><td>返回</td><td>{@code Flux<AgentEvent>}</td><td>{@code Flux<Event>}</td></tr>
 *   <tr><td>枚举</td><td>{@code AgentEventType}</td><td>{@code EventType}</td></tr>
 *   <tr><td>数量</td><td>31</td><td>6</td></tr>
 *   <tr><td>用途</td><td>细粒度 UI（打字机、工具调用过程）</td><td>粗粒度（只要结果/思考两类）</td></tr>
 * </table>
 *
 * <p>指南说的「32 种类型化事件」基本对（实际 31 种，可能含 ALL 计数差异）。
 * 我在 D2 只查到粗粒度那套就说「指南错了」，是<b>下结论太早</b>。
 */
public class EventTypesDemo {

    public static void main(String[] args) {
        System.out.println("=== 两套事件系统 ===\n");

        // ---------- 粗粒度：EventType ----------
        System.out.println("[粗粒度] io.agentscope.core.agent.EventType");
        System.out.println("  数量: " + EventType.values().length);
        for (EventType t : EventType.values()) {
            System.out.printf("    %-14s %s%n", t, describeCoarse(t));
        }

        // ---------- 细粒度：AgentEventType ----------
        System.out.println("\n[细粒度] io.agentscope.core.event.AgentEventType");
        AgentEventType[] all = AgentEventType.values();
        System.out.println("  数量: " + all.length);
        for (AgentEventType t : all) {
            System.out.printf("    %-28s %s%n", t, describeFine(t));
        }

        // ---------- 生命周期图 ----------
        System.out.println("\n=== 一次 call 的细粒度事件顺序（典型）===");
        String[] lifecycle = {
                "AGENT_START          agent 开始",
                "MODEL_CALL_START     请求模型",
                "TEXT_BLOCK_START     文本块开始",
                "TEXT_BLOCK_DELTA     文本增量 ← 打字机效果用这个",
                "TEXT_BLOCK_END       文本块结束",
                "MODEL_CALL_END       模型返回",
                "TOOL_CALL_START      开始调工具（如果有）",
                "TOOL_CALL_DELTA      工具参数增量",
                "TOOL_CALL_END        工具参数完整",
                "TOOL_RESULT_START    工具结果开始",
                "TOOL_RESULT_TEXT_DELTA  工具结果增量",
                "TOOL_RESULT_END      工具结果结束",
                "（回到 MODEL_CALL_START 再循环，直到没有工具调用）",
                "AGENT_RESULT         最终结果",
                "AGENT_END            agent 结束",
        };
        Arrays.stream(lifecycle).forEach(s -> System.out.println("  " + s));

        System.out.println("\n=== 怎么选 ===");
        System.out.println("  做聊天 UI、要打字机效果     → streamEvents() + AgentEventType");
        System.out.println("  只要「在思考 / 出结果」两类 → stream() + EventType");
        System.out.println("  需要取消/中断长任务        → prepareRun() 拿 AgentRun 句柄");
    }

    private static String describeCoarse(EventType t) {
        return switch (t) {
            case REASONING -> "模型思考（含文本，可增量）";
            case TOOL_RESULT -> "工具结果";
            case HINT -> "系统提示";
            case AGENT_RESULT -> "最终结果";
            case SUMMARY -> "压缩摘要";
            case ALL -> "全订阅";
        };
    }

    private static String describeFine(AgentEventType t) {
        return switch (t) {
            // 生命周期
            case AGENT_START -> "agent 开始";
            case AGENT_END -> "agent 结束";
            case AGENT_RESULT -> "最终结果";

            // 模型调用
            case MODEL_CALL_START -> "模型调用开始";
            case MODEL_CALL_END -> "模型调用结束";

            // 文本块（打字机）
            case TEXT_BLOCK_START -> "文本块开始";
            case TEXT_BLOCK_DELTA -> "文本增量 ★ 打字机效果";
            case TEXT_BLOCK_END -> "文本块结束";

            // 思考块（reasoning 模型的思维链）
            case THINKING_BLOCK_START -> "思考块开始";
            case THINKING_BLOCK_DELTA -> "思考增量";
            case THINKING_BLOCK_END -> "思考块结束";

            // 结构化数据块
            case DATA_BLOCK_START -> "结构化数据块开始";
            case DATA_BLOCK_DELTA -> "结构化数据增量";
            case DATA_BLOCK_END -> "结构化数据块结束";

            // 工具调用
            case TOOL_CALL_START -> "工具调用开始";
            case TOOL_CALL_DELTA -> "工具参数增量";
            case TOOL_CALL_END -> "工具参数完整";

            // 工具结果
            case TOOL_RESULT_START -> "工具结果开始";
            case TOOL_RESULT_TEXT_DELTA -> "工具结果文本增量";
            case TOOL_RESULT_DATA_DELTA -> "工具结果数据增量";
            case TOOL_RESULT_END -> "工具结果结束";

            // 控制类
            case EXCEED_MAX_ITERS -> "超过最大迭代";
            case REQUEST_STOP -> "请求停止";
            case HINT_BLOCK -> "系统提示块";
            case ALL_TOOLS_DENIED -> "所有工具被拒";
            case CUSTOM -> "自定义事件";

            // 人机协同（D6 重点）
            case REQUIRE_USER_CONFIRM -> "需要人工确认 ★ HITL";
            case REQUIRE_EXTERNAL_EXECUTION -> "需要外部执行 ★ HITL";
            case USER_CONFIRM_RESULT -> "人工确认结果";
            case EXTERNAL_EXECUTION_RESULT -> "外部执行结果";

            // 子 agent（D13）
            case SUBAGENT_EXPOSED -> "子 agent 暴露 ★ D13";
        };
    }
}
