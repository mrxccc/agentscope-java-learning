# Day 11 复盘 · Spring Boot + WebFlux SSE

> 日期：2026-12-17　实际用时：____ min

## 1. 跑通了什么

```

```

- [ ] `mvn spring-boot:run` 起来了，看到 `Netty started on port 8080`
- [ ] 浏览器里文字是一个个蹦出来的
- [ ] `curl.exe -N` 看到一行行 `event:delta`
- [ ] 强杀 curl 后，服务端日志出现「客户端断开，取消 run=…」
- [ ] alice / bob 隔离验证通过
- [ ] 重启服务后同 session 还能接上

## 2. 三句话总结

| # | 问题 | 答案 |
| :-: | --- | --- |
| 1 | 为什么用 SSE 不用 WebSocket |  |
| 2 | 为什么 Controller 里不能 `block()` |  |
| 3 | 为什么用 `prepareRun` 不用 `streamEvents` |  |

## 3. 实测数据

| 项 | 你的数字 |
| --- | --- |
| SSE 首字节 | ____ ms |
| 阻塞端点首字节 | ____ ms |
| 一次回答的 delta 数 | ____ |

## 4. 断开取消实验

强杀 curl 后，服务端日志里看到了什么？之后还有没有新的 delta？

>

## 5. 心跳实验（删掉 takeUntilOther 之后）

`done` 事件还发得出来吗？前端表现如何？

>

## 6. 卡在哪

| 卡点 | 现象 | 解决 |
| --- | --- | --- |
|  |  |  |

## 7. JDK 21 侧验收

- [ ] 能说出文本块里 `%` 为什么要写 `%%`
- [ ] 能说出文本块的缩进由什么决定
- [ ] 知道 `formatted()` 参数个数不匹配是编译期还是运行期报错

## 8. 打卡

```powershell
cd C:\Users\xcc\.dsh\bot\workspace\agentscope-java-learning
git add -A
git commit -m "day11: Spring Boot SSE"
```
