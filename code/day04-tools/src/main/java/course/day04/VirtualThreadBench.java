package course.day04;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Day 4 · JDK 21 落点：虚拟线程跑阻塞工具
 *
 * <p>问题：工具里调 JDBC / HTTP / 文件 IO 都是阻塞的。平台线程一阻塞就占住一个 OS 线程，
 * 1000 个并发工具调用就需要 1000 个线程。
 *
 * <p>虚拟线程：阻塞时自动让出 carrier，几百个虚拟线程可能只用几个 OS 线程。
 *
 * <p>跑法：
 * <pre>
 * mvn -q exec:java "-Dexec.mainClass=course.day04.VirtualThreadBench"
 * </pre>
 */
public class VirtualThreadBench {

    private static final int TASKS = 500;
    private static final int BLOCK_MS = 100;   // 每次模拟阻塞 100ms

    public static void main(String[] args) throws Exception {
        System.out.println("=== 阻塞任务的线程成本对比 ===");
        System.out.printf("任务数: %d, 每个阻塞: %dms%n", TASKS, BLOCK_MS);
        System.out.println("理想串行耗时: " + (TASKS * BLOCK_MS) + " ms\n");

        // ---------- 平台线程 ----------
        System.out.println("--- 方式 A: 平台线程池（固定 200 个） ---");
        runWith(Executors.newFixedThreadPool(200), "平台线程池");

        // ---------- 虚拟线程（每次一个）----------
        System.out.println("--- 方式 B: 虚拟线程（每任务一个） ---");
        runWith(Executors.newVirtualThreadPerTaskExecutor(), "虚拟线程");

        System.out.println("\n=== 结论 ===");
        System.out.println("注意看上面的耗时：虚拟线程通常明显更快。");
        System.out.println("原因不是「单个任务变快」，而是【并发上限不同】:");
        System.out.println("  平台线程池 = 200 个 -> 500 任务要分 3 轮 -> 至少 300ms");
        System.out.println("  虚拟线程   = 500 个并发 -> 大家都同时等 -> 约 100ms + 调度");
        System.out.println("");
        System.out.println("另外还有内存差异:");
        System.out.println("  平台线程 200 个 -> 约 200MB 栈（每线程 ~1MB 预留）");
        System.out.printf("  虚拟线程 %d 个  -> 几 MB（初始栈几百字节，按需增长）%n", TASKS);
        System.out.println("");
        System.out.println("一句话：虚拟线程把「线程数量」变成了不再稀缺的资源。");
        System.out.println("把平台线程池调大到 500，耗时才会接近 —— 但那时它占的内存就不可接受了。");
    }

    private static void runWith(ExecutorService pool, String label) {
        long start = System.currentTimeMillis();
        try (pool) {
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < TASKS; i++) {
                final int id = i;
                futures.add(pool.submit(() -> blockingTool(id)));
            }
            int ok = 0;
            for (Future<String> f : futures) {
                if (f.get() != null) ok++;
            }
            long cost = System.currentTimeMillis() - start;
            System.out.printf("  完成 %d/%d 个，耗时 %d ms%n", ok, TASKS, cost);
        } catch (Exception e) {
            System.out.println("  失败: " + e);
        }
    }

    /** 模拟一个阻塞的工具调用。 */
    private static String blockingTool(int id) {
        try {
            Thread.sleep(BLOCK_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
        return "task-" + id + " on " + Thread.currentThread().getName();
    }
}
