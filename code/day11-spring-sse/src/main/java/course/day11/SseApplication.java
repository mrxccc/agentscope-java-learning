package course.day11;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import reactor.core.publisher.Hooks;

import jakarta.annotation.PostConstruct;

/**
 * Day 11 · 把 agent 挂到 HTTP 上（Spring Boot + WebFlux SSE）
 *
 * <p>启动后打开 http://localhost:8080 就能看到流式输出。
 *
 * <p>JDK 21 落点：{@link ChatPage} 里用文本块 + {@code formatted()} 拼 HTML 模板。
 */
@SpringBootApplication
public class SseApplication {

    public static void main(String[] args) {
        SpringApplication.run(SseApplication.class, args);
    }

    /**
     * 过滤「取消导致的假异常」。
     *
     * <p>背景：客户端断开时我们调 {@code run.cancel()}，这会打断模型 HTTP 客户端里
     * 正在阻塞的读操作（{@code java.net.http} 抛 {@code InterruptedException}）。
     * 此时订阅者已经走了，这个异常没人接，Reactor 就打印
     * {@code Operator called default onErrorDropped} —— 线上会变成一堆假告警。
     *
     * <p>它不是 bug，是取消的必然产物，所以在这里降级成 DEBUG。
     * <b>只过滤这一类</b>，其余 dropped 错误照常打 ERROR。
     */
    @PostConstruct
    void quietCancellationNoise() {
        Hooks.onErrorDropped(e -> {
            var log = org.slf4j.LoggerFactory.getLogger(SseApplication.class);
            if (causedByInterrupt(e)) {
                log.debug("取消产生的已丢弃异常: {}", e.toString());
            } else {
                log.error("未处理的 Reactor 异常被丢弃", e);
            }
        });
    }

    /** 沿整条 cause 链找 InterruptedException —— 取消一定会在某个深度留下它。 */
    private static boolean causedByInterrupt(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof InterruptedException
                    || t instanceof java.util.concurrent.CancellationException
                    || t instanceof java.io.InterruptedIOException) {
                return true;
            }
            if (t.getCause() == t) break;
        }
        return false;
    }
}
