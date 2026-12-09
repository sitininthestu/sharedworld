param(
    [string]$PublicUrl = 'http://127.0.0.1:8787',
    [string]$PackagePath = $PSScriptRoot
)
$ErrorActionPreference = 'Stop'
$origin = [Uri]$PublicUrl
if (!$origin.IsAbsoluteUri -or $origin.UserInfo -or $origin.Query -or $origin.Fragment -or $origin.AbsolutePath -ne '/') {
    throw 'PublicUrl must be an origin, such as https://example.trycloudflare.com.'
}
if ($origin.Scheme -ne 'https' -and $PublicUrl.TrimEnd('/') -ne 'http://127.0.0.1:8787') {
    throw 'Remote clients require an HTTPS backend URL.'
}
# Never inherit developer/test bypasses from another shell session.
Get-ChildItem Env: | Where-Object { $_.Name -like 'SW_*' } | ForEach-Object { Remove-Item -LiteralPath ('Env:' + $_.Name) }
$root = [IO.Path]::GetFullPath($PackagePath)
$exe = Join-Path $root 'swcore.exe'
if (!(Test-Path -LiteralPath $exe)) { throw 'swcore.exe is missing. Extract the entire backend package first.' }
$data = Join-Path $root 'backend-data'
New-Item -ItemType Directory -Path $data -Force | Out-Null
$keyPath = Join-Path $data 'signing-key.txt'
if (!(Test-Path -LiteralPath $keyPath)) {
    $bytes = New-Object byte[] 32
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    [IO.File]::WriteAllText($keyPath, [Convert]::ToBase64String($bytes))
}
$env:SW_SIGNING_SECRET = [IO.File]::ReadAllText($keyPath).Trim()
$env:SW_PUBLIC_BASE_URL = $PublicUrl.TrimEnd('/')
$env:SW_ACTIVE_STORAGE_PROVIDER = 'r2'
$env:SW_FS_BLOB_ROOT = Join-Path $data 'blobs'
$env:SW_ALLOW_DEV_AUTH = 'false'
$env:SW_ALLOW_DEV_INSECURE_E4MC = 'false'
$env:SW_ALLOW_DEV_GOOGLE_OAUTH = 'false'
$env:SW_TEST_ROUTES = 'false'
$env:SW_S3_LINK_ENABLED = 'false'
Write-Host 'SharedWorld test backend. Keep this window open while testing.'
Write-Host ('Backend address: ' + $env:SW_PUBLIC_BASE_URL)
Write-Host 'Saves stay in backend-data. Both players must use this same backend address.'
try {
    & $exe --db (Join-Path $data 'sharedworld.db') --listen '127.0.0.1:8787' --metrics-listen '127.0.0.1:9464'
    if ($LASTEXITCODE -ne 0) { throw "Backend exited with code $LASTEXITCODE." }
} finally {
    Remove-Item Env:SW_SIGNING_SECRET -ErrorAction SilentlyContinue
}
