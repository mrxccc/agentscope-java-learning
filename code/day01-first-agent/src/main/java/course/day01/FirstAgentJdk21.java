package course.day01;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.UserMessage;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.memory.compaction.CompactionConfig;

import java.nio.file.Path;
import java.util.List;

/**
 * Day 1 · JDK 21 特性 + 第一个 Agent 的最小交集。
 *
 * <p>今天只引入 JDK 21 的 <b>三样</b>东西，因为它们和 AgentScope 的使用方式直接相关：
 *
 * <ol>
 *   <li><b>record</b>（JDK 16 正式，21 全面可用）—— AgentScope 的 {@code RuntimeContext.put}
 *       就是用 Class 当 key 存取 POJO，record 是最自然的载体。</li>
 *   <li><b>文本块</b>（JDK 15）—— system prompt 通常多行，别再拼 {@code "\n" +}。</li>
 *   <li><b>虚拟线程</b>（JDK 21 正式）—— AgentScope 内核是响应式的，但你写工具经常是阻塞的
 *       （JDBC、HTTP、文件）。虚拟线程让"阻塞式工具"也能拿到接近非阻塞的吞吐。</li>
 * </ol>
 *
 * <p>{@code StructuredTaskScope}（JDK 21 预览 → JDK 25 正式）今天先不碰，
 * 它必须加 {@code --enable-preview} 才能编译（JDK 21 上就是「预览 API，默认禁用」报错），
 * 而 preview 编译出的 class 只能在**同一个** JDK 版本上跑。等 W3 讲子 agent 并发委派时再单独开一个模块演示。
 */
public class FirstAgentJdk21 {

    /**
     * ① record：一次定义完的不变数据载体，自动有 equals/hashCode/toString/访问器。
     *
     * <p>紧凑构造器（compact constructor）不写参数列表、不写赋值语句，
     * 编译器会自动把参数赋给字段。你只在这里放校验逻辑。
     */
    public record Learner(String name, String goal) {
        public Learner {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("name 不能为空");
            }
            if (goal == null || goal.isBlank()) {
                throw new IllegalArgumentException("goal 不能为空");
            }
        }
    }

    /**
     * ② 文本块：多行 system prompt 三引号写完，缩进自动按最小公共缩进去掉。
     */
    private static final String SYS_PROMPT = """
            你是一个帮助用户做笔记的助手。
            回答简洁，不要客套话。
            如果用户提供了姓名和目标，记住它们，之后被问到要能答出来。
            """;

    public static void main(String[] args) {
        // 无 key 也能跑的自检：只验证 JDK 21 三件套 + 环境，不调模型
        boolean dryRun = args.length > 0 && "--dry-run".equals(args[0]);

        String model = System.getenv().getOrDefault("AGENTSCOPE_MODEL", "deepseek:deepseek-chat");
        Learner learner = new Learner("天宇", "准备一个关于 ReAct 的技术分享");

        System.out.println("使用模型: " + model);
        System.out.printf("学习者: %s → %s%n", learner.name(), learner.goal());

        if (dryRun) {
            jdk21SelfCheck();
            return;
        }

        String keyVar = switch (model.substring(0, model.indexOf(':'))) {
            case "deepseek" -> "DEEPSEEK_API_KEY";
            case "dashscope" -> "DASHSCOPE_API_KEY";
            case "openai" -> "OPENAI_API_KEY";
            case "anthropic" -> "ANTHROPIC_API_KEY";
            case "gemini" -> "GEMINI_API_KEY";
            default -> null;   // ollama 不需要 key
        };
        if (keyVar != null && System.getenv(keyVar) == null) {
            System.err.printf("%n⚠️  环境变量 %s 没有设置，无法调用模型。%n", keyVar);
            System.err.println("   两个选择：");
            System.err.println("     1) 设置 key:  $env:" + keyVar + " = \"sk-xxxx\"");
            System.err.println("     2) 先跑自检:  mvn -q exec:java \"-Dexec.mainClass=course.day01.FirstAgentJdk21\" \"-Dexec.args=--dry-run\"");
            System.exit(1);
        }

        System.out.println();

        HarnessAgent agent = HarnessAgent.builder()
                .name("note-taker")
                .sysPrompt(SYS_PROMPT)
                .model(model)
                .workspace(Path.of(".agentscope/workspace"))
                .compaction(CompactionConfig.builder()
                        .triggerMessages(30)
                        .keepMessages(10)
                        .build())
                .build();

        RuntimeContext ctx = RuntimeContext.builder()
                .sessionId("jdk21-session")
                .userId("alice")
                .build();

        System.out.println("=== 第一轮 ===");
        String opening = "我叫%s，今天准备%s。".formatted(learner.name(), learner.goal());
        agent.call(new UserMessage(opening), ctx)
                .doOnNext(msg -> System.out.println(msg.getTextContent()))
                .block();

        System.out.println("\n=== 第二轮（验证记忆落盘）===");
        agent.call(new UserMessage("我叫什么？我今天要干什么？"), ctx)
                .doOnNext(msg -> System.out.println(msg.getTextContent()))
                .block();

        // ③ 虚拟线程：每个"用户"一个虚拟线程，互不抢平台线程。
        //    这里只是演示写法，真正的多用户并发在 D11 用 WebFlux 做。
        System.out.println("\n=== 虚拟线程演示：3 个独立会话并发 ===");
        List<Learner> learners = List.of(
                new Learner("阿宝", "学 Redis 缓存设计"),
                new Learner("小美", "学 Spring Boot 自动配置"),
                new Learner("老王", "学 JVM 调优"));

        List<Thread> threads = learners.stream()
                .map(l -> Thread.ofVirtual().name("vt-" + l.name()).unstarted(() -> {
                    // 每个 learner 独立 session，互不串台
                    RuntimeContext c = RuntimeContext.builder()
                            .userId("u-" + l.name())
                            .sessionId("s-" + l.name())
                            .build();
                    String reply = agent.call(new UserMessage(
                                    "我叫%s，我想%s。请用一句话确认。".formatted(l.name(), l.goal())), c)
                            .map(m -> m.getTextContent())
                            .block();
                    System.out.printf("[%s] %s%n", Thread.currentThread().getName(), reply);
                }))
                .toList();

        threads.forEach(Thread::start);
        threads.forEach(t -> {
            try {
                t.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        System.out.println("\n=== 跑完了，去检查这两处 ===");
        System.out.println("工作区: " + Path.of(".agentscope/workspace").toAbsolutePath());
        System.out.println("状  态: " + Path.of(System.getProperty("user.home"), ".agentscope", "state", "note-taker"));
    }

    /**
     * 不调模型的自检：验证 JDK 21 三件套真的生效了。
     * 没配 API key 的晚上先跑这个，也能拿到今天的 JDK 21 分数。
     */
    private static void jdk21SelfCheck() {
        System.out.println("\n=== JDK 21 自检（不调模型）===");
        System.out.println("Java 版本 : " + System.getProperty("java.version"));
        System.out.println("Java 厂商 : " + System.getProperty("java.vendor"));

        // ① 文本块：打印出来看缩进是否符合预期
        System.out.println("\n[1] 文本块 —— SYS_PROMPT 共 " + SYS_PROMPT.length() + " 字符");
        SYS_PROMPT.lines().forEach(line -> System.out.println("    |" + line));

        // ② record：toString 自动生成，不是 @1a2b3c
        Learner l = new Learner("自检同学", "验证 record");
        System.out.println("\n[2] record —— " + l);
        System.out.println("    自动 equals: " + l.equals(new Learner("自检同学", "验证 record")));
        System.out.println("    自动 hashCode: " + l.hashCode());

        // record 紧凑构造器的校验真的会生效
        try {
            new Learner("", "空名字应该被拒");
            System.out.println("    ❌ 紧凑构造器没生效");
        } catch (IllegalArgumentException e) {
            System.out.println("    ✅ 紧凑构造器拦住了空名字: " + e.getMessage());
        }

        // ③ 虚拟线程：isVirtual() 必须是 true
        System.out.println("\n[3] 虚拟线程");
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var f = executor.submit(() -> {
                Thread t = Thread.currentThread();
                return "isVirtual=" + t.isVirtual() + ", name=" + t.getName();
            });
            System.out.println("    " + f.get());
        } catch (Exception e) {
            System.out.println("    ❌ 虚拟线程执行失败: " + e);
        }
        System.out.println("    （JDK 17 上这里会是 isVirtual=false 或编译失败）");

        // ④ switch 模式匹配：D3 事件分发的主力，今天先看一眼
        System.out.println("\n[4] switch 模式匹配（D3 会用）");
        Object[] samples = {"一段文本", 42, 3.14, new Learner("模式", "匹配")};
        for (Object o : samples) {
            String desc = switch (o) {
                case String s when s.length() > 3 -> "长字符串(" + s.length() + ")";
                case String s -> "短字符串(" + s.length() + ")";
                case Integer i -> "整数" + i;
                case Double d -> "小数" + d;
                case Learner lr -> "学习者" + lr.name();
                default -> "未知类型";
            };
            System.out.printf("    %-10s → %s%n", o.getClass().getSimpleName(), desc);
        }

        System.out.println("\n=== 自检结束。三样全 ✅ 就说明 JDK 21 环境没问题 ===");
        System.out.println("下一步：设置 API key，去掉 --dry-run 再跑一次真正的 agent。");
    }
}
