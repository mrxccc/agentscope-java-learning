package course.day11;

import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.memory.compaction.CompactionConfig;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Path;

/**
 * 装配 agent 单例。
 *
 * <p><b>今天第一个要点：agent 是单例，不是每个请求 new 一个。</b>
 * AgentScope 的 agent 本身不持有会话数据，会话靠 {@code RuntimeContext(userId, sessionId)}
 * 定位。所以一个 bean 能服务所有用户，这也是它能水平扩展的根本原因。
 *
 * <p>反例（很多教程这么写，是错的）：
 * <pre>
 * // 每个请求 new 一个 → 每次都要重建工具、重连模型、丢掉预热，还很难做限流
 * HarnessAgent agent = HarnessAgent.builder()...build();
 * </pre>
 */
@Configuration
public class AgentConfig {

    @Bean
    public HarnessAgent harnessAgent() {
        return HarnessAgent.builder()
                .name("sse-agent")
                .sysPrompt("你是一个简洁的助手。回答控制在三句话内，不要用 Markdown 标题。")
                .model("deepseek:deepseek-chat")
                .workspace(Path.of(".agentscope/workspace"))
                .compaction(CompactionConfig.builder()
                        .triggerMessages(30)
                        .keepMessages(10)
                        .build())
                .build();
    }
}
