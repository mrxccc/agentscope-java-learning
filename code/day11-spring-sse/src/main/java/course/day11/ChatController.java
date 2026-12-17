package course.day11;

import io.agentscope.core.agent.AgentRun;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.message.UserMessage;
import io.agentscope.harness.agent.HarnessAgent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * SSE 端点。
 *
 * <p>今天的三个要点全在这个类里：
 * <ol>
 *   <li><b>事件映射</b>：{@code Flux<AgentEvent>} → {@code Flux<ServerSentEvent<String>}，
 *       不是字符串拼接，也不是先攒完再发。</li>
 *   <li><b>不许 block</b>：整个方法直接返回 Flux，WebFlux 的 event loop 线程不会被占住。</li>
 *   <li><b>断开要取消</b>：用 {@code prepareRun} 拿句柄，{@code doOnCancel} 里 {@code cancel()}。</li>
 * </ol>
 */
@RestController
public class ChatController {

    private static final Logger log = LoggerFactory.getLogger(ChatController.class);

    private final HarnessAgent agent;

    public ChatController(HarnessAgent agent) {
        this.agent = agent;
    }

    /** 聊天页。JDK 21 文本块 + formatted()，见 ChatPage。 */
    @GetMapping(value = "/", produces = MediaType.TEXT_HTML_VALUE)
    public String index() {
        return ChatPage.HTML;
    }

    /**
     * 流式对话。
     *
     * <p>返回类型是 {@code Flux<ServerSentEvent<String>>}，Spring 自动按
     * {@code text/event-stream} 编码，一个元素一个 {@code data:} 块。
     */
    @GetMapping(value = "/api/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> chat(
            @RequestParam String userId,
            @RequestParam String sessionId,
            @RequestParam String text) {

        RuntimeContext ctx = RuntimeContext.builder()
                .userId(userId)
                .sessionId(sessionId)
                .build();

        // 用 prepareRun 而不是 streamEvents：拿得到句柄，客户端断开时才能取消
        AgentRun<AgentEvent> run = agent.prepareRun(
                List.of(new UserMessage(text)), ctx);

        AtomicBoolean finished = new AtomicBoolean(false);
        // 用 Sinks 给心跳一个「主流程结束」的信号，见下方说明
        Sinks.Empty<Void> bodyFinished = Sinks.empty();

        Flux<ServerSentEvent<String>> body = run.stream()
                // 取消时上游会抛 CancellationException，此刻下游已无人接收，
                // 不在这里吞掉就会冒成 onErrorDropped 噪音日志
                .onErrorResume(CancellationException.class, e -> Flux.empty())
                // ① 事件 → SSE。只有两类事件需要推给前端，其余丢掉
                .flatMap(ev -> switch (ev) {
                    case TextBlockDeltaEvent t ->
                            Mono.just(sse("delta", t.getDelta()));
                    case ToolCallStartEvent t ->
                            Mono.just(sse("tool", t.getToolCallName()));
                    default -> Mono.empty();
                })
                // ② 正常结束标记，前端据此停止 loading
                .concatWith(Mono.fromSupplier(() -> {
                    finished.set(true);
                    return sse("done", run.runId());
                }))
                .doFinally(sig -> bodyFinished.tryEmitEmpty());

        // ③ 心跳：15 秒没事件就发一个注释行，防止中间代理掐断长连接。
        //    注意 takeUntilOther(bodyFinished)：interval 是无限流，不掐它 Flux.merge 永远不结束。
        Flux<ServerSentEvent<String>> heartbeat = Flux.interval(Duration.ofSeconds(15))
                .map(i -> ServerSentEvent.<String>builder().comment("keep-alive").build())
                .takeUntilOther(bodyFinished.asMono());

        return Flux.merge(body, heartbeat)
                // ④ 关键：客户端断开（关标签页、拔网线）时取消上游
                .doOnCancel(() -> {
                    if (!finished.get()) {
                        log.info("客户端断开，取消 run={}", run.runId());
                        run.cancel();
                    }
                })                // 取消不是错误：客户端走了就别刷 ERROR 日志，否则线上全是假告警
                .doOnError(e -> {
                    if (!(e instanceof CancellationException)) {
                        log.error("SSE 异常 run={}", run.runId(), e);
                    }
                })
                .onErrorResume(e -> e instanceof CancellationException
                        ? Flux.empty()
                        : Flux.just(sse("error", e.getClass().getSimpleName())));
    }

    /**
     * 非流式对照端点。
     *
     * <p>只用来对比：它要等模型全部说完才返回第一字节，体验上差一个数量级。
     */
    @PostMapping(value = "/api/chat-blocking", produces = MediaType.APPLICATION_JSON_VALUE)
    public Mono<String> blocking(@RequestBody ChatRequest req) {
        RuntimeContext ctx = RuntimeContext.builder()
                .userId(req.userId())
                .sessionId(req.sessionId())
                .build();
        return agent.call(List.of(new UserMessage(req.text())), ctx)
                .map(msg -> msg.getTextContent());
    }

    private static ServerSentEvent<String> sse(String event, String data) {
        // data 里的换行必须拆成多行 data:，否则前端只收到第一行
        return ServerSentEvent.<String>builder()
                .event(event)
                .data(data == null ? "" : data)
                .build();
    }

    public record ChatRequest(String userId, String sessionId, String text) {}
}
