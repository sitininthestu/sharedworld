param([string]$JdkPath = $env:JAVA_HOME)
$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$outputDirectory = Join-Path $repoRoot 'build\world-sync-security'
New-Item -ItemType Directory -Force -Path $outputDirectory | Out-Null
if ($JdkPath) {
    $compiler = Join-Path $JdkPath 'bin\javac.exe'
    $runtime = Join-Path $JdkPath 'bin\java.exe'
} else {
    $compiler = (Get-Command javac -ErrorAction Stop).Source
    $runtime = (Get-Command java -ErrorAction Stop).Source
}
$sourceRoot = Join-Path $repoRoot 'packages\fabric\src'
$sources = @(
    'main\java\link\sharedworld\api\SharedWorldModels.java'
    'main\java\link\sharedworld\sync\LocalWorldHasher.java'
    'main\java\link\sharedworld\sync\PreparedWorldFile.java'
    'main\java\link\sharedworld\sync\WorldFilePaths.java'
    'main\java\link\sharedworld\sync\DownloadPlanPaths.java'
    'main\java\link\sharedworld\sync\SharedWorldPack.java'
    'test\java\link\sharedworld\sync\WorldSyncSecurityChecks.java'
) | ForEach-Object { Join-Path $sourceRoot $_ }
& $compiler --release 17 -encoding UTF-8 -d $outputDirectory @sources
if ($LASTEXITCODE -ne 0) { throw 'World sync security checks did not compile.' }
& $runtime -Xmx128m -cp $outputDirectory link.sharedworld.sync.WorldSyncSecurityChecks
if ($LASTEXITCODE -ne 0) { throw 'World sync security checks failed.' }
