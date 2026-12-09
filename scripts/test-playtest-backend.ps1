param([Parameter(Mandatory=$true)][string]$PackagePath)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath $PackagePath).Path
$shell = (Get-Process -Id $PID).Path
$stdout = Join-Path $root 'smoke-stdout.log'
$stderr = Join-Path $root 'smoke-stderr.log'
$script = Join-Path $root 'Start-Backend.ps1'
$process = Start-Process -FilePath $shell -ArgumentList @('-NoProfile','-File',('"' + $script + '"')) -WindowStyle Hidden -PassThru -RedirectStandardOutput $stdout -RedirectStandardError $stderr
try {
    $ready = $false
    for ($i = 0; $i -lt 60; $i++) {
        if ($process.HasExited) { throw ('Backend failed: ' + [IO.File]::ReadAllText($stderr)) }
        try { $ready = (Invoke-WebRequest 'http://127.0.0.1:9464/healthz' -TimeoutSec 1).Content.Trim() -eq 'ok' } catch {}
        if ($ready) { break }
        Start-Sleep -Milliseconds 500
    }
    if (!$ready) { throw 'Backend did not become healthy.' }
    $challenge = Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:8787/auth/challenge'
    if (!$challenge) { throw 'Authentication challenge failed.' }
    $worlds = Invoke-WebRequest -Uri 'http://127.0.0.1:8787/worlds' -SkipHttpErrorCheck
    if ([int]$worlds.StatusCode -ne 401) { throw 'World access did not require authentication.' }
    $dev = Invoke-WebRequest -Method Post -Uri 'http://127.0.0.1:8787/auth/dev-complete' -ContentType 'application/json' -Body '{"playerUuid":"11111111-1111-1111-1111-111111111111","playerName":"Test","devAuthSecret":"dev-secret"}' -SkipHttpErrorCheck
    if ([int]$dev.StatusCode -lt 400) { throw 'Developer authentication must be disabled.' }
    if (!(Test-Path -LiteralPath (Join-Path $root 'backend-data/sharedworld.db'))) { throw 'Persistent database was not created.' }
    Write-Host 'PASS: native backend startup, migrations, health, auth challenge, unauthenticated denial and disabled dev auth.'
} finally {
    # The launcher owns a child executable; terminate only that process tree.
    if (!$process.HasExited) { & taskkill.exe /PID $process.Id /T /F | Out-Null }
}
