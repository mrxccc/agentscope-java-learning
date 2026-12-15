package course.day08;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.middleware.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * Day 8 · 自定义 Middleware
 *
 * <p>五个切入位置，全部是 default 方法，按需覆写：
 * <pre>
 * onAgent()        整个 agent 调用前后
 * onReasoning()    模型推理（生成回复）前后
 * onActing()       工具执行前后
 * onModelCall()    真正发 HTTP 请求模型前后  ← 限流/计费放这
 * onSystemPrompt() 修改 system prompt        ← 返回 Mono&lt;String&gt;
 * </pre>
 *
 * <p>核心模式：<b>拿 next 函数，决定调不调用、前后做什么</b>。
 *
 * <pre>
 * return next.apply(input)
 *         .doOnSubscribe(s -> before())
 *         .doFinally(sig -> after());
 * </pre>
 *
 * <p>这跟 Spring 的 HandlerInterceptor、Servlet 的 Filter 是同一个思路。
 */
public class AuditMiddleware implements MiddlewareBase {

    private final AtomicInteger modelCalls = new AtomicInteger();
    private final AtomicInteger actings = new AtomicInteger();

    /** 多个 middleware 的执行顺序，数字小的先执行。 */
    @Override
    public int order() {
        return 100;
    }

    /**
     * 整个 agent 调用 —— 最外层，一次 call 只进一次。
     */
    @Override
    public Flux<AgentEvent> onAgent(Agent agent, RuntimeContext ctx, AgentInput input,
                                    Function<AgentInput, Flux<AgentEvent>> next) {
        long t0 = System.nanoTime();
        System.out.printf("%n[MW/onAgent] 开始 userId=%s session=%s msgs=%d%n",
                ctx.getUserId(), ctx.getSessionId(), input.msgs().size());

        return next.apply(input)
                .doFinally(sig -> System.out.printf("[MW/onAgent] 结束 %s，耗时 %dms%n",
                        sig, (System.nanoTime() - t0) / 1_000_000));
    }

    /**
     * 模型调用 —— 每次真正请求模型时触发（含工具后的二次调用）。
     * 限流、计费、prompt 审计都放这里。
     */
    @Override
    public Flux<AgentEvent> onModelCall(Agent agent, RuntimeContext ctx, ModelCallInput input,
                                        Function<ModelCallInput, Flux<AgentEvent>> next) {
        int n = modelCalls.incrementAndGet();
        long t0 = System.nanoTime();
        System.out.printf("[MW/onModelCall #%d] 输入 %d 条消息，%d 个工具%n",
                n, input.messages().size(), input.tools().size());

        return next.apply(input)
                .doFinally(sig -> System.out.printf("[MW/onModelCall #%d] 完成，%dms%n",
                        n, (System.nanoTime() - t0) / 1_000_000));
    }

    /**
     * 工具执行 —— 模型决定调工具后触发。
     */
    @Override
    public Flux<AgentEvent> onActing(Agent agent, RuntimeContext ctx, ActingInput input,
                                     Function<ActingInput, Flux<AgentEvent>> next) {
        int n = actings.incrementAndGet();
        String names = input.toolCalls().stream()
                .map(t -> t.getName())
                .reduce((a, b) -> a + ", " + b)
                .orElse("(none)");
        System.out.printf("[MW/onActing #%d] 执行工具: %s%n", n, names);
        return next.apply(input);
    }

    /**
     * 修改 system prompt —— 唯一返回 Mono&lt;String&gt; 的钩子。
     *
     * <p>这里演示「动态注入当前时间到 prompt」，不改变原 prompt 逻辑，只追加。
     * 注意：这个钩子没有 next 函数，你直接返回最终字符串。
     */
    @Override
    public Mono<String> onSystemPrompt(Agent agent, RuntimeContext ctx, String prompt) {
        String injected = prompt + "\n\n[系统提示] 当前用户: " + ctx.getUserId()
                + "，时间: " + java.time.LocalTime.now().withNano(0);
        System.out.printf("[MW/onSystemPrompt] prompt %d → %d 字符%n",
                prompt.length(), injected.length());
        return Mono.just(injected);
    }

    public int modelCallCount() { return modelCalls.get(); }
    public int actingCount() { return actings.get(); }
}
