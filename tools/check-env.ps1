# 环境检查（当前 PowerShell 窗口）
#
# 用法（dot-source，前面是「点 + 空格」）：
#   . .\tools\check-env.ps1
#
# 现在系统级 PATH 和 JAVA_HOME 都已正确指向 JDK 21（2026-12-09 修好），
# 所以这个脚本的主要职责是【验证 + 报告】，而不是强行改环境。
# 只有在检测到不对时才动手修，并明确告诉你修了什么。

$jdk21 = 'C:\Program Files\Java\jdk-21'

if (-not (Test-Path $jdk21)) {
    Write-Host "找不到 $jdk21，请先安装 JDK 21。" -ForegroundColor Red
    return
}

$fixed = @()

# ---------- 1. 如果本窗口是改 PATH 之前打开的，这里修一下 ----------
# 环境变量是进程启动快照。改系统设置后，旧窗口还是旧值。
# ⚠️ 这里也不能用 Get-Command：它会缓存解析结果，刚改完 PATH 读不到新值。
function Find-ExeInPath([string]$exeName) {
    foreach ($dir in ($env:PATH -split ';')) {
        if ($dir -eq '') { continue }
        $candidate = Join-Path $dir $exeName
        if (Test-Path -LiteralPath $candidate -PathType Leaf) { return $candidate }
    }
    return $null
}

$javaExe = Find-ExeInPath 'java.exe'
$javacExe = Find-ExeInPath 'javac.exe'

if ($javaExe -notmatch 'jdk-21' -or $javacExe -notmatch 'jdk-21') {
    Write-Host "本窗口的 PATH 是旧的（改系统设置之前开的窗口），正在修正…" -ForegroundColor Yellow

    # ⚠️ 两个坑叠在一起，必须都处理：
    #   坑1：注册表里存的是 %JAVA_HOME%\bin，直接赋值给 $env:PATH 不会展开
    #   坑2：[Environment]::GetEnvironmentVariable('PATH','Machine') 会拿【当前进程】
    #        的 JAVA_HOME 去展开！老窗口的 JAVA_HOME 可能是错的，于是读出来的 PATH 也是错的。
    #        实测：进程 JAVA_HOME=x 时，读出来的 Machine PATH 开头是 "x\bin"
    #   所以必须从注册表读【未展开的原始值】，再用正确的 jh 手动展开。

    $jh = [Environment]::GetEnvironmentVariable('JAVA_HOME', 'Machine')
    if (-not $jh) { $jh = $jdk21 }

    $subKey = 'SYSTEM\CurrentControlSet\Control\Session Manager\Environment'
    $base = @()

    # Machine 级：从注册表读原始值
    $rk = [Microsoft.Win32.Registry]::LocalMachine.OpenSubKey($subKey)
    if ($rk) {
        $rawMachine = $rk.GetValue('Path', '', [Microsoft.Win32.RegistryValueOptions]::DoNotExpandEnvironmentNames)
        $rk.Close()
        if ($rawMachine) {
            $expanded = $rawMachine -replace '%JAVA_HOME%', $jh
            $base += ($expanded -split ';')
        }
    }

    # User 级：同理，从注册表读原始值
    $rkUser = [Microsoft.Win32.Registry]::CurrentUser.OpenSubKey('Environment')
    if ($rkUser) {
        $rawUser = $rkUser.GetValue('Path', '', [Microsoft.Win32.RegistryValueOptions]::DoNotExpandEnvironmentNames)
        $rkUser.Close()
        if ($rawUser) {
            $expanded = $rawUser -replace '%JAVA_HOME%', $jh
            $base += ($expanded -split ';')
        }
    }

    # 去重保序
    $seen = @{}
    $clean = @()
    foreach ($p in $base) {
        if ($p -eq '') { continue }
        $k = $p.ToLower()
        if (-not $seen.ContainsKey($k)) { $seen[$k] = $true; $clean += $p }
    }
    $env:PATH = $clean -join ';'
    $env:JAVA_HOME = $jh
    $fixed += 'PATH / JAVA_HOME'
}

# ---------- 2. 编码 ----------
$chcp = 'C:\Windows\System32\chcp.com'
if (Test-Path $chcp) { & $chcp 65001 > $null }

# ---------- 3. 报告 ----------
Write-Host ""
Write-Host "【JDK】" -ForegroundColor Cyan
$javaExe = Find-ExeInPath 'java.exe'
$javacExe = Find-ExeInPath 'javac.exe'
Write-Host "  JAVA_HOME = $env:JAVA_HOME"
Write-Host "  java      = $javaExe"
Write-Host "  javac     = $javacExe"
if ($javacExe) {
    Write-Host "  javac 版本 = $(& $javacExe -version 2>&1 | Select-Object -First 1)"
}
$mvnExe = Find-ExeInPath 'mvn.cmd'
if ($mvnExe) {
    $mvnJava = & $mvnExe -v 2>&1 | Select-String 'Java version' | Select-Object -First 1
    Write-Host "  maven 用之 = $mvnJava"
}

# ---------- 4. 模型 key ----------
Write-Host ""
Write-Host "【模型 key】" -ForegroundColor Cyan
$keyVar = if ($env:AGENTSCOPE_MODEL -and $env:AGENTSCOPE_MODEL -match '^(\w+):') { $matches[1] } else { 'deepseek' }
$keyMap = @{
    deepseek = 'DEEPSEEK_API_KEY'; openai = 'OPENAI_API_KEY'; dashscope = 'DASHSCOPE_API_KEY'
    glm = 'ZHIPUAI_API_KEY'; kimi = 'MOONSHOT_API_KEY'; anthropic = 'ANTHROPIC_API_KEY'
    gemini = 'GEMINI_API_KEY'; ollama = $null
}
$needKey = $keyMap[$keyVar]
$keyOk = $true
if ($needKey) {
    $val = [Environment]::GetEnvironmentVariable($needKey, 'Process')
    if ([string]::IsNullOrWhiteSpace($val)) {
        $userVal = [Environment]::GetEnvironmentVariable($needKey, 'User')
        if ([string]::IsNullOrWhiteSpace($userVal)) {
            Write-Host "  ❌ $needKey 未设置" -ForegroundColor Red
            Write-Host "     设一次：`$env:$needKey = `"sk-xxxx`"" -ForegroundColor Yellow
            $keyOk = $false
        } else {
            Write-Host "  ⚠️  $needKey 已在用户级设置，本窗口没拿到" -ForegroundColor Yellow
            Write-Host "     关掉本窗口重开，或在本窗口再设一次" -ForegroundColor Yellow
            $keyOk = $false
        }
    } else {
        Write-Host "  ✅ $needKey 已设置" -ForegroundColor Green
    }
}

# ---------- 5. 结论 ----------
Write-Host ""
$jdkOk = ($javaExe -match 'jdk-21') -and ($javacExe -match 'jdk-21') -and ($env:JAVA_HOME -match 'jdk-21')

if ($jdkOk -and $keyOk) {
    Write-Host "✅ 环境就绪，可以开始。" -ForegroundColor Green
} elseif ($jdkOk) {
    Write-Host "✅ JDK 21 正常；模型 key 还没配好（见上）。" -ForegroundColor Yellow
    Write-Host "   先跑 --dry-run 也能拿到 JDK 21 的分数。" -ForegroundColor Yellow
} else {
    Write-Host "❌ JDK 不对，先修这个再往下走。" -ForegroundColor Red
}

if ($fixed.Count -gt 0) {
    Write-Host ""
    Write-Host "（本次已修正：$($fixed -join ', ')）" -ForegroundColor DarkGray
}
