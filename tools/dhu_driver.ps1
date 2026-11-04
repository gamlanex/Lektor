# Runs the Android Auto DHU with a piped console: lines written to dhu_cmd.txt are sent to it,
# its output goes to dhu_out.txt. Ends when the DHU exits.
$dir = Split-Path -Parent $MyInvocation.MyCommand.Path
$cmdFile = Join-Path $dir "dhu_cmd.txt"
$outFile = Join-Path $dir "dhu_out.txt"
Remove-Item $cmdFile, $outFile -ErrorAction SilentlyContinue
$exe = "$env:LOCALAPPDATA\Android\Sdk\extras\google\auto\desktop-head-unit.exe"

$psi = New-Object System.Diagnostics.ProcessStartInfo $exe
$psi.WorkingDirectory = Split-Path $exe
$psi.UseShellExecute = $false
$psi.RedirectStandardInput = $true
$psi.RedirectStandardOutput = $true
$psi.RedirectStandardError = $true
$p = [System.Diagnostics.Process]::Start($psi)
$stdin = New-Object System.IO.StreamWriter($p.StandardInput.BaseStream, (New-Object System.Text.UTF8Encoding $false))
$stdin.AutoFlush = $true
$stdin.WriteLine("")

$outTask = $p.StandardOutput.ReadLineAsync()
$errTask = $p.StandardError.ReadLineAsync()
while (-not $p.HasExited) {
    while ($outTask.IsCompleted) {
        if ($null -ne $outTask.Result) { Add-Content $outFile $outTask.Result }
        $outTask = $p.StandardOutput.ReadLineAsync()
    }
    while ($errTask.IsCompleted) {
        if ($null -ne $errTask.Result) { Add-Content $outFile ("ERR " + $errTask.Result) }
        $errTask = $p.StandardError.ReadLineAsync()
    }
    if (Test-Path $cmdFile) {
        $lines = Get-Content $cmdFile
        Remove-Item $cmdFile
        foreach ($l in $lines) { $stdin.WriteLine($l); Add-Content $outFile "> $l" }
    }
    Start-Sleep -Milliseconds 200
}
Add-Content $outFile "DHU exited $($p.ExitCode)"
