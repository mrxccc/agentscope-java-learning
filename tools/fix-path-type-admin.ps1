# 修复 PATH 的值类型为 REG_EXPAND_SZ（必须管理员权限）
#
# 背景：
#   PATH 里写了 %JAVA_HOME%\bin，但如果 PATH 的类型是 REG_SZ（普通字符串），
#   Windows 不会展开 %VAR%，于是 "java" 直接找不到。
#
#   只有类型是 REG_EXPAND_SZ（可扩展字符串）时才展开。
#   而 [Environment]::SetEnvironmentVariable('PATH', ...) 写入的类型是 REG_SZ！
#   这就是坑：用 .NET 的 API 写环境变量，永远得不到 REG_EXPAND_SZ。
#
#   必须用 Microsoft.Win32.Registry 直接 SetValue 并指定 ExpandString。

$ErrorActionPreference = 'Stop'

$id = [Security.Principal.WindowsIdentity]::GetCurrent()
if (-not (New-Object Security.Principal.WindowsPrincipal($id)).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Write-Host "❌ 需要管理员权限。" -ForegroundColor Red
    exit 1
}

$sub = 'SYSTEM\CurrentControlSet\Control\Session Manager\Environment'
$rk = [Microsoft.Win32.Registry]::LocalMachine.OpenSubKey($sub, $true)

if (-not $rk) {
    Write-Host "❌ 打不开注册表键" -ForegroundColor Red
    exit 1
}

# 用 DoNotExpandEnvironmentNames 拿到**原始值**（含 %JAVA_HOME% 字面量）
$raw = $rk.GetValue('Path', $null, [Microsoft.Win32.RegistryValueOptions]::DoNotExpandEnvironmentNames)
$kindBefore = $rk.GetValueKind('Path')
Write-Host "修改前类型: $kindBefore" -ForegroundColor Yellow
Write-Host "原始值前 80 字符: $($raw.Substring(0, [Math]::Min(80, $raw.Length)))" -ForegroundColor DarkGray

# 备份
$backup = "$env:USERPROFILE\PATH-raw-backup-$(Get-Date -Format yyyyMMdd-HHmmss).txt"
$raw | Out-File -FilePath $backup -Encoding UTF8
Write-Host "已备份到: $backup" -ForegroundColor DarkGray

# 关键：用 ExpandString 类型写入，值保持 %JAVA_HOME%\bin 不变
$rk.SetValue('Path', $raw, [Microsoft.Win32.RegistryValueKind]::ExpandString)
$kindAfter = $rk.GetValueKind('Path')
$rk.Close()

Write-Host ""
Write-Host "修改后类型: $kindAfter" -ForegroundColor Green

if ($kindAfter -ne 'ExpandString') {
    Write-Host "❌ 写入失败，类型还是 $kindAfter" -ForegroundColor Red
    exit 1
}

# 广播变更
$sig = @'
[DllImport("user32.dll", SetLastError = true, CharSet = CharSet.Auto)]
public static extern IntPtr SendMessageTimeout(IntPtr hWnd, uint Msg, UIntPtr wParam, string lParam, uint fuFlags, uint uTimeout, out UIntPtr lpdwResult);
'@
try {
    $t = Add-Type -MemberDefinition $sig -Name 'W32Env2' -Namespace W32b -PassThru
    $r = [UIntPtr]::Zero
    $t::SendMessageTimeout([IntPtr]0xffff, 0x1A, [UIntPtr]::Zero, 'Environment', 2, 5000, [ref]$r) | Out-Null
} catch {}

Write-Host ""
Write-Host "✅ 已修复。PATH 现在是 ExpandString，%JAVA_HOME% 会正常展开。" -ForegroundColor Green
Write-Host ""
Write-Host "验证：开一个新的 cmd 窗口，执行" -ForegroundColor Cyan
Write-Host "  echo %PATH% | findstr /i jdk    ← 应该看到展开后的完整路径"
Write-Host "  java -version                    ← 应该看到 21.0.4"
