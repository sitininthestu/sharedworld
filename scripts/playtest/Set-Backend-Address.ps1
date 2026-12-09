param([string]$BackendUrl)
$ErrorActionPreference = 'Stop'
if (!$BackendUrl) { $BackendUrl = Read-Host 'Paste the HTTPS backend address from BACKEND-ADDRESS.txt' }
$url = [Uri]$BackendUrl.Trim()
if (!$url.IsAbsoluteUri -or $url.Scheme -ne 'https' -or $url.UserInfo -or $url.Query -or $url.Fragment -or $url.AbsolutePath -ne '/') {
    throw 'Enter just the HTTPS backend address, without a path or query.'
}
$config = Join-Path $PSScriptRoot 'config'
New-Item -ItemType Directory -Path $config -Force | Out-Null
$body = @{ backend = @{ baseUrl = $url.AbsoluteUri.TrimEnd('/') }; hosting = @{}; ui = @{lastMultiplayerView = 'SHAREDWORLD'} } | ConvertTo-Json -Depth 4
[IO.File]::WriteAllText((Join-Path $config 'sharedworld-client.json'), $body)
Write-Host 'Ready. Copy this package''s mods and config folders into your separate Fabric 26.2 test instance.'
Write-Host 'Both players need the same address. Keep Custom join address blank to use e4mc.'
