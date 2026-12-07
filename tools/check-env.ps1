# 环境检查 / 修正（当前 PowerShell 窗口）
#
# 用法（必须 dot-source，前面是「点 + 空格」）：
#   . .\tools\check-env.ps1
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
# Maven / Gradle 等工具读这个，它才是「当前 JDK」
$env:JAVA_HOME = $jdk21

# ---------- 2. PATH：从系统环境重建，不在当前值上累加 ----------
# 关键：不能拿 $env:PATH 反复拼接。同一窗口多次 dot-source 会累积重复项，
# 一旦某次拼接出错（缺分号），错误会被固化下来，再也恢复不了。
# 所以每次都从 Machine + User 的原始值重建。
$base = @()
foreach ($scope in @('Machine', 'User')) {
    $v = [Environment]::GetEnvironmentVariable('PATH', $scope)
    if ($v) { $base += ($v -split ';') }
}

# 去掉旧的 jdk-17 / jdk-21 条目，避免两条 java 打架
$filtered = $base | Where-Object { $_ -ne '' -and $_ -notmatch '\\jdk-17\\bin' -and $_ -notmatch '\\jdk-21\\bin' }

# 本 Bot 的 shell 可能拿到极简 PATH，补上必需目录
$fallbacks = @(
    'C:\Users\xcc\devlop\software\maven\apache-maven-3.6.3\bin',
    'C:\Windows\System32',
    'C:\Windows'
)
foreach ($f in $fallbacks) {
    if ($filtered -notcontains $f) { $filtered += $f }
}

# 去重保序
$seen = @{}
$clean = @()
foreach ($p in ((@("$jdk21\bin") + $filtered))) {
    $k = $p.ToLower()
    if (-not $seen.ContainsKey($k)) { $seen[$k] = $true; $clean += $p }
}
$env:PATH = $clean -join ';'

# ---------- 3. 编码 ----------
# 控制台默认 GBK，中文输出会乱码。65001 = UTF-8
$chcp = 'C:\Windows\System32\chcp.com'
if (Test-Path $chcp) { & $chcp 65001 > $null }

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

# ---------- 5. 模型 key ----------
# 只报告「有没有」，绝不打印值
$keyVar = if ($env:AGENTSCOPE_MODEL -and $env:AGENTSCOPE_MODEL -match '^(\w+):') { $matches[1] } else { 'deepseek' }
$keyMap = @{
    deepseek  = 'DEEPSEEK_API_KEY'
    openai    = 'OPENAI_API_KEY'
    dashscope = 'DASHSCOPE_API_KEY'
    glm       = 'ZHIPUAI_API_KEY'
    kimi      = 'MOONSHOT_API_KEY'
    anthropic = 'ANTHROPIC_API_KEY'
    gemini    = 'GEMINI_API_KEY'
    ollama    = $null
}
$needKey = $keyMap[$keyVar]
$keyOk = $true
if ($needKey) {
    $val = [Environment]::GetEnvironmentVariable($needKey, 'Process')
    if ([string]::IsNullOrWhiteSpace($val)) {
        $userVal = [Environment]::GetEnvironmentVariable($needKey, 'User')
        if ([string]::IsNullOrWhiteSpace($userVal)) {
            Write-Host "❌ 模型 key：$needKey 未设置（provider=$keyVar）" -ForegroundColor Red
            Write-Host "   设一次：`$env:$needKey = `"sk-xxxx`"" -ForegroundColor Yellow
            $keyOk = $false
        } else {
            Write-Host "⚠️  $needKey 已在用户级设置，但本窗口没有（环境变量是进程快照）" -ForegroundColor Yellow
            Write-Host "   解法：关掉本窗口重开，或在本窗口再设一次" -ForegroundColor Yellow
            $keyOk = $false
        }
    } else {
        Write-Host "模型 key  = $needKey 已设置 ✅" -ForegroundColor Green
    }
}

# ---------- 6. 断言 ----------
$ok = $true
if ($javaExe -notmatch 'jdk-21') { Write-Host "❌ java 不是 21：$javaExe" -ForegroundColor Red; $ok = $false }
if ($javacExe -notmatch 'jdk-21') { Write-Host "❌ javac 不是 21：$javacExe" -ForegroundColor Red; $ok = $false }
if ($env:JAVA_HOME -notmatch 'jdk-21') { Write-Host "❌ JAVA_HOME 不是 21" -ForegroundColor Red; $ok = $false }
if (-not (Get-Command mvn -ErrorAction SilentlyContinue)) { Write-Host "❌ PATH 里找不到 mvn" -ForegroundColor Red; $ok = $false }

if ($ok -and $keyOk) {
    Write-Host ""
    Write-Host "✅ 环境就绪：JDK 21 + Maven + 模型 key 都在，可以开始。" -ForegroundColor Green
} elseif ($ok) {
    Write-Host ""
    Write-Host "✅ JDK 21 和 Maven 没问题，但模型 key 还没配好（见上）。" -ForegroundColor Yellow
    Write-Host "   先跑 --dry-run 也能拿到今天的 JDK 21 分数。" -ForegroundColor Yellow
} else {
    Write-Host ""
    Write-Host "有项目不正常，先把上面标红的修掉。" -ForegroundColor Yellow
}

Write-Host ""
Write-Host "提示：只影响当前窗口。新开窗口要重新执行一次（或用新窗口，它的快照本来就是 21）。" -ForegroundColor DarkGray
