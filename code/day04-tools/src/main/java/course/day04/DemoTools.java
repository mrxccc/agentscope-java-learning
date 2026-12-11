package course.day04;

import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Day 4 · 注解式工具（@Tool）
 *
 * <p>三个工具，覆盖三种典型形态：
 * <ol>
 *   <li><b>只读查询</b>：{@code readOnly=true, concurrencySafe=true} —— 可以并发执行</li>
 *   <li><b>写操作</b>：{@code readOnly=false} —— 必须串行，且该走审批（D6）</li>
 *   <li><b>阻塞型</b>：内部 sleep / IO —— 用虚拟线程跑，不占平台线程</li>
 * </ol>
 *
 * <p>注意返回类型：直接返回 {@code String} 最简单，框架自动包成 ToolResultBlock。
 * 失败时想明确告诉模型「这是错误」，用 {@code ToolResultBlock.error(...)}。
 */
public class DemoTools {

    /** 模拟一个数据库。 */
    private final Map<String, Order> db = new ConcurrentHashMap<>();

    public record Order(String id, String user, String status, int amount) {}

    public DemoTools() {
        db.put("SO-2024-001", new Order("SO-2024-001", "alice", "已发货", 199));
        db.put("SO-2024-002", new Order("SO-2024-002", "bob", "待付款", 88));
        db.put("SO-2024-003", new Order("SO-2024-003", "alice", "已完成", 358));
    }

    // ==================== 1. 只读工具 ====================

    /**
     * 只读 + 并发安全。
     *
     * <p>{@code readOnly=true} 让框架知道这个工具没有副作用（可用于权限决策、并发调度）。
     * {@code concurrencySafe=true} 表示多个调用可以同时执行。
     */
    @Tool(
            name = "get_order",
            description = "查询订单详情。只读，可并发调用。订单号形如 SO-2024-001。",
            readOnly = true,
            concurrencySafe = true
    )
    public String getOrder(
            @ToolParam(name = "orderId", description = "订单号，形如 SO-2024-001")
            String orderId) {

        Order o = db.get(orderId);
        if (o == null) {
            // ⚠️ 关键：这里返回字符串，模型只能看到文字，不知道"失败"
            return "找不到订单: " + orderId;
        }
        return "%s | 用户=%s | 状态=%s | 金额=%d".formatted(o.id(), o.user(), o.status(), o.amount());
    }

    // ==================== 2. 写工具 ====================

    /**
     * 写操作。{@code readOnly=false} 是默认值，但显式写出来更好读。
     *
     * <p>{@code concurrencySafe=false} 表示不能并发（同一个资源可能被改）。
     */
    @Tool(
            name = "cancel_order",
            description = "取消订单。这是写操作，会改变订单状态。",
            readOnly = false,
            concurrencySafe = false
    )
    public String cancelOrder(
            @ToolParam(name = "orderId", description = "要取消的订单号")
            String orderId) {

        Order old = db.get(orderId);
        if (old == null) {
            return "❌ 订单不存在: " + orderId;
        }
        if ("已完成".equals(old.status())) {
            return "❌ 订单已完成，不能取消: " + orderId;
        }

        db.put(orderId, new Order(old.id(), old.user(), "已取消", old.amount()));
        return "✅ 已取消订单 " + orderId + "（原状态: " + old.status() + "）";
    }

    // ==================== 3. 阻塞型工具 ====================

    /**
     * 模拟一个慢操作（比如调外部 API、查慢库）。
     *
     * <p>这里用 {@code Thread.sleep} 模拟阻塞。真实场景是 JDBC / HTTP。
     *
     * <p><b>重点</b>：这种阻塞工具在虚拟线程上跑成本极低。D4 的 JDK 21 落点就是这个。
     */
    @Tool(
            name = "now_time",
            description = "获取当前时间。模拟一个慢操作（内部 sleep 200ms）。",
            readOnly = true,
            concurrencySafe = true
    )
    public String nowTime() {
        try {
            Thread.sleep(200);   // 模拟阻塞 IO
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "被中断";
        }
        return LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
                + "（执行线程: " + Thread.currentThread().getName()
                + ", 是否虚拟线程: " + Thread.currentThread().isVirtual() + "）";
    }

    /** 给测试用：看当前数据库内容。 */
    public Map<String, Order> snapshot() {
        return Map.copyOf(db);
    }
}
