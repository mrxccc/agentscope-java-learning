# 在当前 PowerShell 窗口切到 JDK 21，并统一编码
#
# 用法（必须用 dot-source，前面有一个点 + 空格）：
#   . .\tools\use-jdk21.ps1
#
# 为什么要 dot-source：
#   `.\tools\use-jdk21.ps1` 会在子作用域里跑，脚本结束时 $env:JAVA_HOME 的修改就丢了。
#   前面加点号 = 在当前作用域执行，环境变量才留得住。

$jdk = 'C:\Program Files\Java\jdk-21'

if (-not (Test-Path $jdk)) {
    Write-Host "找不到 $jdk，请先安装 JDK 21。" -ForegroundColor Red
    return
}

$env:JAVA_HOME = $jdk

# 把 jdk-21\bin 放到最前，其余 PATH 原样保留（只去掉 jdk-17\bin，避免两条 java 打架）
$parts = $env:PATH -split ';' | Where-Object { $_ -ne '' -and $_ -notmatch '\\jdk-17\\bin' }
$env:PATH = (@("$jdk\bin") + $parts) -join ';'

# 控制台代码页切 UTF-8：不切的话中文输出是乱码（GBK/UTF-8 混用）
# 65001 = UTF-8。PowerShell 里 chcp 的输出会污染返回值，所以丢弃。
chcp 65001 > $null

$ver = & "$jdk\bin\java.exe" -version 2>&1 | Select-Object -First 1
Write-Host "JAVA_HOME = $env:JAVA_HOME" -ForegroundColor Green
Write-Host "java      = $ver" -ForegroundColor Green

if (Get-Command mvn -ErrorAction SilentlyContinue) {
    Write-Host ("maven     = " + (mvn -v 2>&1 | Select-Object -First 1)) -ForegroundColor Green
} else {
    Write-Host "警告：当前 PATH 里找不到 mvn。" -ForegroundColor Yellow
}

Write-Host "编码      = UTF-8 (chcp 65001)" -ForegroundColor Green
Write-Host ""
Write-Host "提示：这个改动只影响当前窗口。新开窗口要重新执行一次。" -ForegroundColor DarkGray
