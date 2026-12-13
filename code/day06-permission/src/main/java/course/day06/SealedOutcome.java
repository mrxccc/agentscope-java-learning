package course.day06;

/**
 * Day 6 · JDK 21 落点：密封接口 + 穷尽 switch（JEP 409 + 441）
 *
 * <p>权限决策只有几种结果。用 {@code sealed} 把它们锁死，让编译器帮你检查
 * 「有没有漏处理某一种」。
 *
 * <p>对比：
 * <pre>
 * // JDK 17：枚举 + switch，漏了 default 也能编译，运行时才炸
 * switch (behavior) {
 *     case ALLOW -> ...
 *     case DENY -> ...
 *     // 忘了 ASK，编译器不管
 * }
 *
 * // JDK 21 sealed + switch：漏一个直接编译错
 * sealed interface Outcome permits Allow, Deny, Ask {}
 * switch (outcome) {
 *     case Allow a -> ...
 *     case Deny d -> ...
 *     case Ask k -> ...
 *     // 加第四个实现时，这里会编译报错 —— 提醒你处理
 * }
 * </pre>
 *
 * <p>注意：AgentScope 自己的 {@code PermissionDecision} 是 {@code final class}
 * 配 {@code PermissionBehavior} 枚举，不是 sealed。所以这里演示的是
 * <b>你自己写业务代码时</b>怎么用这个特性。
 */
public class SealedOutcome {

    /** 权限决策的三种结果。sealed 限定只有这三个实现。 */
    public sealed interface Outcome permits Allow, Deny, Ask, Rewrite {}

    /** 放行。 */
    public record Allow(String reason) implements Outcome {}

    /** 拒绝。 */
    public record Deny(String reason) implements Outcome {}

    /** 需要人工确认。 */
    public record Ask(String prompt) implements Outcome {}

    /** 改写参数后放行。 */
    public record Rewrite(java.util.Map<String, Object> newInput, String reason) implements Outcome {}

    /**
     * 穷尽 switch —— 没有 default，编译器保证覆盖全部四种。
     *
     * <p>如果之后有人给 {@code Outcome} 加了第五个 permits，这个方法会立刻编译报错。
     */
    public static String describe(Outcome o) {
        return switch (o) {
            case Allow a -> "[ALLOW] " + a.reason();
            case Deny d -> "[DENY] " + d.reason();
            case Ask k -> "[ASK] " + k.prompt();
            case Rewrite r -> "[REWRITE] " + r.reason() + " → " + r.newInput();
        };
    }

    /** 用 record 模式解构 + 守卫条件。 */
    public static boolean isDangerous(Outcome o) {
        return switch (o) {
            case Deny d when d.reason().contains("敏感") -> true;
            case Rewrite r when r.newInput().containsKey("path") -> true;
            default -> false;
        };
    }

    public static void main(String[] args) {
        System.out.println("=== sealed + 穷尽 switch 演示 ===\n");

        Outcome[] all = {
                new Allow("只读操作"),
                new Deny("租户不匹配"),
                new Ask("写操作需要确认"),
                new Rewrite(java.util.Map.of("path", "/safe/file"), "路径被规范化")
        };

        for (Outcome o : all) {
            System.out.println(describe(o));
        }

        System.out.println("\n=== 守卫条件 ===");
        for (Outcome o : all) {
            System.out.printf("  %-40s 危险=%s%n", describe(o), isDangerous(o));
        }

        System.out.println("""

                === 关键点 ===
                describe() 和 isDangerous() 的 switch 里都没有 default。
                因为 Outcome 是 sealed，编译器知道只有 4 个实现。

                如果哪天给 permits 加上第五种（比如 Suspend），
                上面两个方法会立刻编译报错 —— 这就是 sealed 的价值：
                「把运行时的漏处理提前到编译期」。
                """);
    }
}
