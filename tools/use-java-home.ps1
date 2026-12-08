# 把系统 PATH 里的 JDK 路径改成 %JAVA_HOME%\bin 引用（必须管理员权限）
#
# 用法（管理员 PowerShell）：
#   powershell -ExecutionPolicy Bypass -File tools\use-java-home.ps1
#
# 为什么这么做：
#   原来 PATH 里写死了 "C:\Program Files\Java\jdk-21\bin"。
#   以后要换 JDK 25、11、17，得同时改 JAVA_HOME 和 PATH 两处，容易漏。
#   改成 %JAVA_HOME%\bin 之后，只改 JAVA_HOME 一个变量就够了。
#
# ⚠️ Windows 的关键限制：
#   Machine PATH 里的 %VAR% 只能展开【Machine 级】变量。
#   如果 JAVA_HOME 只在 User 级设置，%JAVA_HOME% 在 Machine PATH 里会原样保留、不展开。
#   所以本脚本会确保 JAVA_HOME 设在 Machine 级。

$ErrorActionPreference = 'Stop'

$id = [Security.Principal.WindowsIdentity]::GetCurrent()
if (-not (New-Object Security.Principal.WindowsPrincipal($id)).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Write-Host "❌ 需要管理员权限。请用「以管理员身份运行」打开 PowerShell。" -ForegroundColor Red
    exit 1
}

$key = 'HKLM:\SYSTEM\CurrentControlSet\Control\Session Manager\Environment'
$sub = 'SYSTEM\CurrentControlSet\Control\Session Manager\Environment'
$jdk21 = 'C:\Program Files\Java\jdk-21'
$ref = '%JAVA_HOME%\bin'

if (-not (Test-Path (Join-Path $jdk21 'bin\javac.exe'))) {
    Write-Host "❌ 找不到 $jdk21\bin\javac.exe" -ForegroundColor Red
    exit 1
}

# ---------- 1. 先确保 JAVA_HOME 在 Machine 级 ----------
[Environment]::SetEnvironmentVariable('JAVA_HOME', $jdk21, 'Machine')
Write-Host "JAVA_HOME (Machine) = $jdk21" -ForegroundColor Green

# ---------- 2. 备份 + 读原始值 ----------
# ⚠️ 不能用 (Get-ItemProperty ...).Path —— 它返回的是【已展开】的值，
#    再写回去就会把 %JAVA_HOME% 变成硬编码路径。
$rkRead = [Microsoft.Win32.Registry]::LocalMachine.OpenSubKey($sub)
$raw = $rkRead.GetValue('Path', $null, [Microsoft.Win32.RegistryValueOptions]::DoNotExpandEnvironmentNames)
$rkRead.Close()
$backup = "$env:USERPROFILE\PATH-backup-$(Get-Date -Format yyyyMMdd-HHmmss).txt"
$raw | Out-File -FilePath $backup -Encoding UTF8
Write-Host "已备份 PATH 到: $backup" -ForegroundColor DarkGray

# ---------- 3. 删掉所有硬编码的 JDK 条目 ----------
$removed = @()
$parts = $raw -split ';' | Where-Object {
    if ($_ -match 'jdk-\d' -or $_ -match 'Oracle\\Java\\javapath') {
        $script:removed += $_
        return $false
    }
    $_ -ne ''
}
Write-Host ""
Write-Host "删除的条目:" -ForegroundColor Yellow
$removed | ForEach-Object { Write-Host "  - $_" }

# ---------- 4. 插入 %JAVA_HOME%\bin 到最前 ----------
$parts = @($ref) + ($parts | Where-Object { $_ -ne $ref })
$newPath = $parts -join ';'

if ($newPath.Length -gt 2047) {
    Write-Host ""
    Write-Host "⚠️  新 PATH 长度 $($newPath.Length) 超过 2047，可能被截断，已中止。" -ForegroundColor Red
    exit 1
}

# ⚠️ 关键坑：不能用 [Environment]::SetEnvironmentVariable('PATH', ...)
#    它永远写成 REG_SZ（普通字符串），%JAVA_HOME% 不会被展开 → java 找不到
#    必须用 Registry.SetValue 并指定 ExpandString
$rk = [Microsoft.Win32.Registry]::LocalMachine.OpenSubKey($sub, $true)
$rk.SetValue('Path', $newPath, [Microsoft.Win32.RegistryValueKind]::ExpandString)
$kind = $rk.GetValueKind('Path')
$rk.Close()

Write-Host ""
Write-Host "✅ 已更新（PATH 类型 = $kind）" -ForegroundColor Green
Write-Host ""
Write-Host "新的 JAVA_HOME 相关条目:" -ForegroundColor Green
($newPath -split ';') | Where-Object { $_ -match 'JAVA_HOME|jdk|javapath' } | ForEach-Object { Write-Host "  $_" }
Write-Host ""
Write-Host "验证方式：关掉所有窗口重开，执行"
Write-Host "  echo `$env:JAVA_HOME"
Write-Host "  java -version"
Write-Host "  javac -version"
Write-Host ""
Write-Host "以后换 JDK 只改一处："
Write-Host "  [Environment]::SetEnvironmentVariable('JAVA_HOME','C:\Program Files\Java\jdk-25','Machine')" -ForegroundColor Cyan
Write-Host "  （改完重开窗口即可，不用再动 PATH）"

# ---------- 5. 广播变更 ----------
$sig = @'
[DllImport("user32.dll", SetLastError = true, CharSet = CharSet.Auto)]
public static extern IntPtr SendMessageTimeout(IntPtr hWnd, uint Msg, UIntPtr wParam, string lParam, uint fuFlags, uint uTimeout, out UIntPtr lpdwResult);
'@
try {
    $t = Add-Type -MemberDefinition $sig -Name 'Win32Env' -Namespace W32 -PassThru
    $r = [UIntPtr]::Zero
    $t::SendMessageTimeout([IntPtr]0xffff, 0x1A, [UIntPtr]::Zero, 'Environment', 2, 5000, [ref]$r) | Out-Null
    Write-Host ""
    Write-Host "已广播环境变量变更通知" -ForegroundColor DarkGray
} catch {}
