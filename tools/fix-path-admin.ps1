# 把系统级 java / javac 切到 JDK 21（必须管理员权限运行）
#
# 用法（在管理员 PowerShell 里）：
#   powershell -ExecutionPolicy Bypass -File tools\fix-path-admin.ps1
#
# 这个脚本做三件事：
#   1. 删掉 Machine PATH 里那条缺了 \bin 的 C:\Program Files\Java\jdk-17
#   2. 删掉 javapath（它指向 JRE 1.8，会让 java 变成 1.8）
#   3. 把 C:\Program Files\Java\jdk-21\bin 插到 Machine PATH 最前面
#   4. 设 Machine JAVA_HOME = C:\Program Files\Java\jdk-21

$ErrorActionPreference = 'Stop'

$id = [Security.Principal.WindowsIdentity]::GetCurrent()
$principal = New-Object Security.Principal.WindowsPrincipal($id)
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Write-Host "❌ 需要管理员权限。请用「以管理员身份运行」打开 PowerShell 再来。" -ForegroundColor Red
    exit 1
}

$key = 'HKLM:\SYSTEM\CurrentControlSet\Control\Session Manager\Environment'
$sub = 'SYSTEM\CurrentControlSet\Control\Session Manager\Environment'
$jdk21bin = 'C:\Program Files\Java\jdk-21\bin'
$jdk21home = 'C:\Program Files\Java\jdk-21'

if (-not (Test-Path (Join-Path $jdk21home 'bin\javac.exe'))) {
    Write-Host "❌ 找不到 $jdk21home\bin\javac.exe" -ForegroundColor Red
    exit 1
}

# ---------- 1. 备份当前 PATH ----------
# ⚠️ 不能用 (Get-ItemProperty ...).Path —— 它返回【已展开】的值
$rkRead = [Microsoft.Win32.Registry]::LocalMachine.OpenSubKey($sub)
$raw = $rkRead.GetValue('Path', $null, [Microsoft.Win32.RegistryValueOptions]::DoNotExpandEnvironmentNames)
$rkRead.Close()
$backup = "$env:USERPROFILE\PATH-backup-$(Get-Date -Format yyyyMMdd-HHmmss).txt"
$raw | Out-File -FilePath $backup -Encoding UTF8
Write-Host "已备份原 PATH 到: $backup" -ForegroundColor DarkGray

# ---------- 2. 过滤掉有问题的条目 ----------
$parts = $raw -split ';' | Where-Object {
    $_ -ne '' -and
    $_ -notmatch '\\jdk-17$' -and          # 缺 \bin 的那条
    $_ -notmatch '\\jdk-17\\bin' -and      # 万一有带 bin 的
    $_ -notmatch 'Oracle\\Java\\javapath'  # 指向 JRE 1.8
}

Write-Host ""
Write-Host "删除的条目:" -ForegroundColor Yellow
($raw -split ';') | Where-Object {
    $_ -match '\\jdk-17$' -or $_ -match '\\jdk-17\\bin' -or $_ -match 'javapath'
} | ForEach-Object { Write-Host "  - $_" }

# ---------- 3. jdk-21\bin 放最前 ----------
$parts = @($jdk21bin) + ($parts | Where-Object { $_ -ne $jdk21bin })
$newPath = $parts -join ';'

if ($newPath.Length -gt 2047) {
    Write-Host ""
    Write-Host "⚠️  新 PATH 长度 $($newPath.Length) 超过 2047，可能被截断。已中止。" -ForegroundColor Red
    Write-Host "   原值已备份，可用备份恢复。" -ForegroundColor Red
    exit 1
}

# ---------- 4. 写入 ----------
# ⚠️ 关键坑：不能用 [Environment]::SetEnvironmentVariable('PATH', ...)
#    它永远写成 REG_SZ（普通字符串），PATH 里的 %VAR% 不会被展开 → java 直接找不到。
#    必须用 Registry.SetValue 指定 ExpandString。
$rk = [Microsoft.Win32.Registry]::LocalMachine.OpenSubKey($sub, $true)
$rk.SetValue('Path', $newPath, [Microsoft.Win32.RegistryValueKind]::ExpandString)
$kind = $rk.GetValueKind('Path')
$rk.Close()

# JAVA_HOME 是普通字符串，用 API 写没问题
[Environment]::SetEnvironmentVariable('JAVA_HOME', $jdk21home, 'Machine')
Write-Host "（PATH 写入类型 = $kind）" -ForegroundColor DarkGray

Write-Host ""
Write-Host "✅ 已更新系统环境变量" -ForegroundColor Green
Write-Host ""
Write-Host "新的 java 相关条目:" -ForegroundColor Green
($newPath -split ';') | Where-Object { $_ -match 'jdk|java' } | ForEach-Object { Write-Host "  $_" }
Write-Host ""
Write-Host "JAVA_HOME = $([Environment]::GetEnvironmentVariable('JAVA_HOME','Machine'))" -ForegroundColor Green
Write-Host ""
Write-Host "⚠️  必须【关闭所有 PowerShell 窗口后重新打开】才生效（环境变量是进程启动快照）。" -ForegroundColor Yellow

# ---------- 5. 广播环境变量变更（让新开的进程能拿到） ----------
$signature = @'
[DllImport("user32.dll", SetLastError = true, CharSet = CharSet.Auto)]
public static extern IntPtr SendMessageTimeout(IntPtr hWnd, uint Msg, UIntPtr wParam, string lParam, uint fuFlags, uint uTimeout, out UIntPtr lpdwResult);
'@
try {
    $type = Add-Type -MemberDefinition $signature -Name 'Win32SendMessage' -Namespace Win32 -PassThru
    $result = [UIntPtr]::Zero
    $type::SendMessageTimeout([IntPtr]0xffff, 0x1A, [UIntPtr]::Zero, 'Environment', 2, 5000, [ref]$result) | Out-Null
    Write-Host "已广播环境变量变更通知" -ForegroundColor DarkGray
} catch {
    Write-Host "（广播通知失败，但不影响：新开的窗口仍会读到新值）" -ForegroundColor DarkGray
}
