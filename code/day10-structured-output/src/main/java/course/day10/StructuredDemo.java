package course.day10;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.UserMessage;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.memory.compaction.CompactionConfig;

import java.nio.file.Path;
import java.util.List;

/**
 * Day 10 · 结构化输出：让模型直接返回强类型对象
 *
 * <p>两种写法：
 * <ol>
 *   <li>{@code agent.call(msgs, Weather.class)} → {@code Mono<Msg>}，再 {@code getStructuredData}</li>
 *   <li>直接看 Msg 里有什么（对比文本输出）</li>
 * </ol>
 *
 * <p>JDK 21 落点：record 作 DTO + 泛型 {@code Class<T>} 反射。
 */
public class StructuredDemo {

    /** 目标类型。record 最合适：不可变、自动 toString/equals。 */
    public record Weather(
            String location,
            int temperature,
            String condition,
            boolean willRain) {}

    /** 更复杂的嵌套结构。 */
    public record Article(
            String title,
            List<String> tags,
            Author author,
            int wordCount) {}

    public record Author(String name, String role) {}

    public static void main(String[] args) {
        if (System.getenv("DEEPSEEK_API_KEY") == null) {
            System.err.println("需要 DEEPSEEK_API_KEY");
            System.exit(1);
        }

        var agent = HarnessAgent.builder()
                .name("struct-agent")
                .sysPrompt("你是信息提取助手。严格按照要求的结构回答。")
                .model(System.getenv().getOrDefault("AGENTSCOPE_MODEL", "deepseek:deepseek-chat"))
                .workspace(Path.of(".agentscope/workspace"))
                .compaction(CompactionConfig.builder().triggerMessages(40).keepMessages(15).build())
                .build();

        var ctx = RuntimeContext.builder().userId("alice").sessionId("d10").build();

        // ---------- 1. 简单 record ----------
        System.out.println("=== 1. 单层 record ===");
        Msg m1 = agent.call(
                new UserMessage("旧金山现在多云，18 度，今天不会下雨。请提取成结构化数据。"),
                Weather.class).block();

        if (m1 != null && m1.hasStructuredData()) {
            Weather w = m1.getStructuredData(Weather.class);
            System.out.println("  " + w);
            System.out.println("  location=" + w.location()
                    + " temp=" + w.temperature()
                    + " rain=" + w.willRain());
        } else {
            System.out.println("  ⚠️ 没有结构化数据，原始文本: " + (m1 == null ? "null" : m1.getTextContent()));
        }

        // ---------- 2. 嵌套 record ----------
        System.out.println("\n=== 2. 嵌套 record ===");
        Msg m2 = agent.call(
                new UserMessage("""
                        请把下面这篇文章的信息提取成结构化数据：
                        标题《AgentScope 上手笔记》，作者张三（架构师），
                        正文 1500 字，标签：Java、Agent、框架。
                        """),
                Article.class).block();

        if (m2 != null && m2.hasStructuredData()) {
            Article a = m2.getStructuredData(Article.class);
            System.out.println("  " + a);
            System.out.println("  作者: " + a.author().name() + " / " + a.author().role());
            System.out.println("  标签: " + a.tags());
        } else {
            System.out.println("  ⚠️ 失败，原始: " + (m2 == null ? "null" : m2.getTextContent()));
        }

        // ---------- 3. JDK 21: 泛型 + record 模式解构 ----------
        System.out.println("\n=== 3. 用 record 模式解构处理结果 ===");
        Msg m3 = agent.call(
                new UserMessage("北京下雨，22 度，需要带伞。"),
                Weather.class).block();

        if (m3 != null && m3.hasStructuredData()) {
            Object raw = m3.getStructuredData(Weather.class);
            // 模式解构：一次拆出四个字段
            if (raw instanceof Weather(String loc, int temp, String cond, boolean rain)) {
                System.out.printf("  地区=%s 温度=%d°C 天气=%s %s%n",
                        loc, temp, cond, rain ? "要带伞" : "不用带伞");
                // 直接判断业务逻辑，不用一长串 getter
                if (temp > 30 && !rain) {
                    System.out.println("  → 高温无雨，注意防晒");
                } else if (rain) {
                    System.out.println("  → 有雨，记得带伞");
                }
            }
        }
    }
}
