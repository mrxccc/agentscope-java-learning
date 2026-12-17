package course.day11;

/**
 * JDK 21 落点：文本块 + {@code String.formatted()}。
 *
 * <p>这里讲三个真会踩的点：
 * <ol>
 *   <li><b>文本块里的 {@code %} 要写成 {@code %%}</b>：因为 {@code formatted()} 把它当格式符。
 *       CSS 的 {@code width: 100%;} 是最常见的炸点。</li>
 *   <li><b>文本块会吃掉公共缩进</b>：结尾的 {@code """} 位置决定缩进基准。</li>
 *   <li><b>{@code \{@code \}} 不转义</b>：文本块不是模板引擎，没有占位符语法。</li>
 * </ol>
 */
final class ChatPage {

    private ChatPage() {}

    private static final String TEMPLATE = """
            <!DOCTYPE html>
            <html lang="zh-CN">
            <head>
              <meta charset="UTF-8">
              <title>AgentScope SSE 演示</title>
              <style>
                body { font-family: system-ui, sans-serif; max-width: 760px; margin: 40px auto; padding: 0 16px; }
                #log { border: 1px solid #ddd; border-radius: 8px; padding: 16px; min-height: 240px;
                       white-space: pre-wrap; line-height: 1.7; }
                .tool { color: #b26a00; font-size: 13px; }
                .meta { color: #888; font-size: 12px; }
                input[type=text] { width: 100%%; padding: 10px; box-sizing: border-box; margin-top: 12px; }
              </style>
            </head>
            <body>
              <h2>AgentScope 流式对话</h2>
              <p class="meta">user=%s　session=%s</p>
              <div id="log"></div>
              <input type="text" id="q" placeholder="输入问题后回车，例如：用三句话介绍 ReAct" autofocus>
              <script>
                const userId = %s, sessionId = %s;
                const log = document.getElementById('log');
                const q = document.getElementById('q');
                let cur = null;

                q.addEventListener('keydown', e => {
                  if (e.key !== 'Enter' || !q.value.trim()) return;
                  const text = q.value.trim();
                  q.value = '';
                  log.textContent += '\\n\\n你> ' + text + '\\nAI> ';
                  cur = null;

                  const url = '/api/chat?userId=' + encodeURIComponent(userId)
                            + '&sessionId=' + encodeURIComponent(sessionId)
                            + '&text=' + encodeURIComponent(text);
                  const es = new EventSource(url);

                  es.addEventListener('delta', ev => {
                    if (cur === null) { cur = document.createElement('span'); log.appendChild(cur); }
                    cur.textContent += ev.data;
                    log.scrollTop = log.scrollHeight;
                  });
                  es.addEventListener('tool', ev => {
                    log.textContent += '\\n[调用工具] ' + ev.data + '\\nAI> ';
                    cur = null;
                  });
                  es.addEventListener('done', () => es.close());
                  es.addEventListener('error', ev => {
                    if (ev.data) log.textContent += '\\n[错误] ' + ev.data;
                    es.close();
                  });
                  es.onerror = () => es.close();
                });
              </script>
            </body>
            </html>
            """;

    /** 演示用的固定用户；真实系统从登录态取。 */
    private static final String USER = "alice";
    private static final String SESSION = "d11-demo";

    static final String HTML = TEMPLATE.formatted(USER, SESSION, quoted(USER), quoted(SESSION));

    /** 拼成 JS 字符串字面量，避免手工加引号出错。 */
    private static String quoted(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
