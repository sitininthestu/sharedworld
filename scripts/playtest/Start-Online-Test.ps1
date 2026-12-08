param([string]$PackagePath = $PSScriptRoot)
$ErrorActionPreference = 'Stop'
$root = [IO.Path]::GetFullPath($PackagePath)
$cloudflared = Join-Path $root 'cloudflared.exe'
if (!(Test-Path -LiteralPath $cloudflared)) { throw 'cloudflared.exe is missing. Extract the whole backend package.' }
$actual = (Get-FileHash -LiteralPath $cloudflared -Algorithm SHA256).Hash.ToLowerInvariant()
if ($actual -ne 'd0e5ea55d46d0d28e5b55029f5a960b08751594634eb75e43652aeeb0082bcba') { throw 'The bundled cloudflared checksum does not match.' }
if (Test-NetConnection -ComputerName 127.0.0.1 -Port 8787 -InformationLevel Quiet -WarningAction SilentlyContinue) {
    throw 'Port 8787 is already in use. Close the previous test backend first.'
}
$data = Join-Path $root 'backend-data'
New-Item -ItemType Directory -Path $data -Force | Out-Null
$log = Join-Path $data 'tunnel.log'
$output = Join-Path $data 'tunnel-output.log'
$tunnel = Start-Process -FilePath $cloudflared -ArgumentList @('tunnel','--no-autoupdate','--url','http://127.0.0.1:8787') -WindowStyle Hidden -PassThru -RedirectStandardError $log -RedirectStandardOutput $output
try {
    $url = $null
    for ($attempt = 0; $attempt -lt 120; $attempt++) {
        if ($tunnel.HasExited) { throw 'The test tunnel exited. Check backend-data/tunnel.log.' }
        if (Test-Path -LiteralPath $log) {
            $match = [regex]::Match([IO.File]::ReadAllText($log), 'https://[a-z0-9-]+\.trycloudflare\.com')
            if ($match.Success) { $url = $match.Value; break }
        }
        Start-Sleep -Milliseconds 500
    }
    if (!$url) { throw 'The tunnel did not return an address within 60 seconds. Check backend-data/tunnel.log.' }
    [IO.File]::WriteAllText((Join-Path $root 'BACKEND-ADDRESS.txt'), $url)
    & (Join-Path $root 'Start-Backend.ps1') -PublicUrl $url -PackagePath $root
} finally {
    if (!$tunnel.HasExited) { Stop-Process -Id $tunnel.Id -ErrorAction SilentlyContinue }
}
