# 环境检查 / 修正（当前 PowerShell 窗口）
#
# 用法（必须 dot-source，前面是「点 + 空格」）：
#   . .\tools\check-env.ps1
#
# 什么时候需要跑：
#   1. 刚开的旧窗口：环境变量是开窗口那一刻的快照，改过 JAVA_HOME 后老窗口还是旧值
#   2. 想确认自己真的在 JDK 21 上：Maven 用 JAVA_HOME，裸敲 java/javac 用 PATH，两套机制
#
# 为什么必须 dot-source：
#   `.\tools\check-env.ps1` 在子作用域运行，脚本结束作用域销毁，改的环境变量全丢。
#   前面加点号 = 在当前作用域执行。

$jdk21 = 'C:\Program Files\Java\jdk-21'

if (-not (Test-Path $jdk21)) {
    Write-Host "找不到 $jdk21，请先安装 JDK 21。" -ForegroundColor Red
    return
}

# ---------- 1. JAVA_HOME ----------
# Maven / Gradle / 大多数 Java 工具都读这个，它才是真正的「当前 JDK」
$env:JAVA_HOME = $jdk21

# ---------- 2. PATH ----------
# 裸敲 `java` / `javac` 走 PATH，和 JAVA_HOME 是两套东西。
# 你机器上 PATH 里 jdk-17\bin 排在最前，所以不改 PATH 的话裸敲还是 17。
$parts = $env:PATH -split ';' | Where-Object { $_ -ne '' -and $_ -notmatch '\\jdk-17\\bin' -and $_ -notmatch '\\jdk-21\\bin' }
$env:PATH = (@("$jdk21\bin") + $parts) -join ';'

# ---------- 3. 编码 ----------
# 控制台默认 GBK，中文输出会乱码。65001 = UTF-8
chcp 65001 > $null

# ---------- 4. 报告 ----------
Write-Host "JAVA_HOME = $env:JAVA_HOME" -ForegroundColor Green

$javaExe = (Get-Command java -ErrorAction SilentlyContinue).Source
$javacExe = (Get-Command javac -ErrorAction SilentlyContinue).Source
Write-Host "java      = $javaExe" -ForegroundColor Green
Write-Host "javac     = $javacExe" -ForegroundColor Green
Write-Host ("javac 版本 = " + (& javac -version 2>&1 | Select-Object -First 1)) -ForegroundColor Green

if (Get-Command mvn -ErrorAction SilentlyContinue) {
    $mvnJava = mvn -v 2>&1 | Select-String 'Java version' | Select-Object -First 1
    Write-Host ("maven 用之 JDK = " + $mvnJava) -ForegroundColor Green
}

# ---------- 5. 断言 ----------
$ok = $true
if ($javaExe -notmatch 'jdk-21') { Write-Host "❌ java 不是 21：$javaExe" -ForegroundColor Red; $ok = $false }
if ($javacExe -notmatch 'jdk-21') { Write-Host "❌ javac 不是 21：$javacExe" -ForegroundColor Red; $ok = $false }
if ($env:JAVA_HOME -notmatch 'jdk-21') { Write-Host "❌ JAVA_HOME 不是 21" -ForegroundColor Red; $ok = $false }

if ($ok) {
    Write-Host ""
    Write-Host "✅ 三处都是 JDK 21，可以开始。" -ForegroundColor Green
} else {
    Write-Host ""
    Write-Host "有项目不是 21，别往下走，先把上面标红的修掉。" -ForegroundColor Yellow
}

Write-Host ""
Write-Host "提示：只影响当前窗口。新开窗口要重新执行一次（或用新窗口，它的快照本来就是 21）。" -ForegroundColor DarkGray
