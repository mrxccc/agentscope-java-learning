package course.day05;

import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;

/**
 * Day 5 · 参数注入：把「登录态」安全地传给工具，而模型看不见。
 *
 * <p>核心机制：<b>没有 {@code @ToolParam} 注解的参数，框架会按类型从 RuntimeContext 里取。</b>
 *
 * <p>对比：
 * <pre>
 * @Tool(name = "greet")
 * public String greet(
 *     @ToolParam(name="greeting") String greeting,   // ← 模型提供，会出现在 schema 里
 *     UserContext user                                // ← 框架注入，schema 里没有
 * ) { ... }
 * </pre>
 *
 * <p>为什么这很重要：模型<b>无法伪造</b> user 参数。它连这个参数存在都不知道。
 * 如果把 userId 写进 prompt，模型可能被诱导传别的值。
 */
public class OrderTools {

    /** 注入的上下文载体。用 record 因为它不可变 —— 工具不该改它。 */
    public record UserContext(String userId, String tenantId, boolean admin) {
        public UserContext {
            if (userId == null || userId.isBlank()) {
                throw new IllegalArgumentException("userId 不能为空");
            }
        }
    }

    /** 模拟数据。key 是 "tenantId:userId:orderId"，天然做了租户隔离。 */
    private final java.util.Map<String, String> db = java.util.Map.of(
            "t-001:alice:SO-001", "手机壳 x1，已发货",
            "t-001:bob:SO-002",   "键盘 x1，待付款",
            "t-002:carol:SO-003", "显示器 x1，已完成"
    );

    // ==================== 1. 参数注入的核心示例 ====================

    /**
     * 关键：第二个参数没有 {@code @ToolParam}，模型看不见它。
     *
     * <p>模型只能提供 orderId。userId 和 tenantId 由框架从 RuntimeContext 注入。
     */
    @Tool(
            name = "get_my_order",
            description = "查询「当前用户自己」的订单详情。只能查到本人的订单。",
            readOnly = true,
            concurrencySafe = true
    )
    public String getMyOrder(
            @ToolParam(name = "orderId", description = "订单号，形如 SO-001")
            String orderId,
            UserContext user) {          // ← 注入，不在 schema 里

        String key = user.tenantId() + ":" + user.userId() + ":" + orderId;
        String found = db.get(key);

        if (found == null) {
            // 不透露「这个订单属于别人」，只说查不到 —— 避免信息泄露
            return "查不到订单 " + orderId + "（只显示你自己的订单）";
        }
        return "%s | %s".formatted(orderId, found);
    }

    // ==================== 2. 用注入做权限判断 ====================

    /**
     * 普通用户只能看自己的；admin 可以看别人的。
     *
     * <p>这个判断逻辑<b>不依赖模型</b>，模型没法绕过。
     */
    @Tool(
            name = "list_orders",
            description = "列出订单。普通用户只列自己的，管理员可列出指定用户的所有订单。",
            readOnly = true,
            concurrencySafe = true
    )
    public String listOrders(
            @ToolParam(name = "targetUser", description = "要查的用户名。只有管理员可以指定别人，普通用户请填自己")
            String targetUser,
            UserContext user) {

        // 核心：谁能查谁，由注入的真实身份决定，不由模型说了算
        String effectiveUser;
        if (user.admin()) {
            effectiveUser = (targetUser == null || targetUser.isBlank()) ? user.userId() : targetUser;
        } else {
            if (targetUser != null && !targetUser.isBlank() && !targetUser.equals(user.userId())) {
                return "❌ 权限不足：你只能查看自己的订单（当前用户: " + user.userId() + "）";
            }
            effectiveUser = user.userId();
        }

        String prefix = user.tenantId() + ":" + effectiveUser + ":";
        var list = db.entrySet().stream()
                .filter(e -> e.getKey().startsWith(prefix))
                .map(e -> "  " + e.getKey().substring(prefix.length()) + " → " + e.getValue())
                .toList();

        if (list.isEmpty()) {
            return "用户 " + effectiveUser + " 没有订单";
        }
        return "用户 " + effectiveUser + " 的订单（租户 " + user.tenantId() + "）:\n" + String.join("\n", list);
    }

    // ==================== 3. JDK 21: record 模式解构 ====================

    /** 一个更复杂的上下文：带嵌套 record。 */
    public record RequestInfo(String traceId, Caller caller) {}
    public record Caller(String userId, String department) {}

    /**
     * 演示 record 模式解构在多参数注入里的用法。
     *
     * <p>注入两个不同的 record，在方法体里拆开用。
     */
    @Tool(
            name = "who_am_i",
            description = "返回当前登录用户的信息（用于自检）。",
            readOnly = true,
            concurrencySafe = true
    )
    public String whoAmI(UserContext user, RequestInfo info) {

        // JDK 21：record 模式解构（不需要写 user.userId() / user.tenantId()）
        if (user instanceof UserContext(String uid, String tid, boolean isAdmin)) {
            String role = isAdmin ? "管理员" : "普通用户";
            String trace = info != null ? info.traceId() : "无";
            return "你是 %s（租户 %s，%s），traceId=%s".formatted(uid, tid, role, trace);
        }
        return "身份未知";
    }
}
