package course.day07;

import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * D7 项目工具集：整合 D4（三形态工具）+ D5（参数注入 + 租户隔离）。
 */
public class ProjectTools {

    /** D5：注入载体。不可变 + 校验。 */
    public record UserContext(String userId, String tenantId, boolean admin) {
        public UserContext {
            if (userId == null || userId.isBlank()) throw new IllegalArgumentException("userId 不能为空");
            if (tenantId == null || tenantId.isBlank()) throw new IllegalArgumentException("tenantId 不能为空");
        }
    }

    public record Ticket(String id, String user, String title, String status) {}

    /** key = "tenantId:userId:ticketId"，天然租户隔离。 */
    private final Map<String, Ticket> db = new ConcurrentHashMap<>();
    private final AtomicInteger seq = new AtomicInteger(1);

    public ProjectTools() {
        seed("alice", "打印不出东西");
        seed("alice", "VPN 连不上");
        seed("bob", "申请新笔记本");
    }

    private void seed(String user, String title) {
        String id = "TK-" + String.format("%03d", seq.getAndIncrement());
        db.put("t-001:" + user + ":" + id, new Ticket(id, user, title, "待处理"));
    }

    // ==================== 只读 ====================

    @Tool(name = "list_tickets",
          description = "列出「当前用户自己」的工单。不传参数，只返回本人的。",
          readOnly = true, concurrencySafe = true)
    public String listTickets(UserContext user) {
        String prefix = user.tenantId() + ":" + user.userId() + ":";
        List<String> lines = db.entrySet().stream()
                .filter(e -> e.getKey().startsWith(prefix))
                .map(e -> "  " + e.getValue().id() + " | " + e.getValue().title() + " | " + e.getValue().status())
                .toList();
        if (lines.isEmpty()) return "你（" + user.userId() + "）没有工单";
        return "你（" + user.userId() + "）的工单:\n" + String.join("\n", lines);
    }

    @Tool(name = "get_ticket",
          description = "按工单号查详情。只能查自己的。工单号形如 TK-001。",
          readOnly = true, concurrencySafe = true)
    public String getTicket(
            @ToolParam(name = "ticketId", description = "工单号，形如 TK-001") String ticketId,
            UserContext user) {
        Ticket t = db.get(user.tenantId() + ":" + user.userId() + ":" + ticketId);
        if (t == null) return "查不到工单 " + ticketId + "（只显示你自己的）";
        return "%s | %s | %s | %s".formatted(t.id(), t.user(), t.title(), t.status());
    }

    // ==================== 写操作（要审批） ====================

    @Tool(name = "close_ticket",
          description = "关闭工单。这是写操作，会改变工单状态。",
          readOnly = false, concurrencySafe = false)
    public String closeTicket(
            @ToolParam(name = "ticketId", description = "要关闭的工单号，形如 TK-001") String ticketId,
            UserContext user) {
        String key = user.tenantId() + ":" + user.userId() + ":" + ticketId;
        Ticket old = db.get(key);
        if (old == null) return "❌ 工单不存在或不属于你: " + ticketId;
        if ("已关闭".equals(old.status())) return "❌ 工单已经关闭了: " + ticketId;
        db.put(key, new Ticket(old.id(), old.user(), old.title(), "已关闭"));
        return "✅ 已关闭 " + ticketId + "（" + old.title() + "）";
    }

    @Tool(name = "create_ticket",
          description = "新建工单。写操作。返回新工单号。",
          readOnly = false, concurrencySafe = false)
    public String createTicket(
            @ToolParam(name = "title", description = "工单标题，一句话说清问题") String title,
            UserContext user) {
        if (title == null || title.isBlank()) return "❌ 标题不能为空";
        String id = "TK-" + String.format("%03d", seq.getAndIncrement());
        db.put(user.tenantId() + ":" + user.userId() + ":" + id,
               new Ticket(id, user.userId(), title, "待处理"));
        return "✅ 已创建 " + id + "：" + title;
    }

    // ==================== 阻塞型 ====================

    @Tool(name = "now_time",
          description = "获取当前时间。内部有 200ms 模拟阻塞。",
          readOnly = true, concurrencySafe = true)
    public String nowTime() {
        try {
            Thread.sleep(200);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "被中断";
        }
        return LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
                + "（线程: " + Thread.currentThread().getName()
                + ", 虚拟: " + Thread.currentThread().isVirtual() + "）";
    }

    public Map<String, Ticket> snapshot() { return Map.copyOf(db); }
}
