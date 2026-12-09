param([string]$JdkPath = $env:JAVA_HOME)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$out = Join-Path $root 'build/direct-cloud'
New-Item -ItemType Directory -Path $out -Force | Out-Null
if ($JdkPath) { $compiler = Join-Path $JdkPath 'bin/javac.exe'; $runtime = Join-Path $JdkPath 'bin/java.exe' }
else { $compiler = (Get-Command javac -ErrorAction Stop).Source; $runtime = (Get-Command java -ErrorAction Stop).Source }
$src = Join-Path $root 'packages/fabric/src'
$sources = @('compat/CompatibilityProfile.java','cloud/CloudControl.java','cloud/CloudControlCodec.java','cloud/ConditionalCloudStore.java','cloud/CloudLeaseClient.java','cloud/ConditionalWriteProbe.java','cloud/CompatibilityFingerprint.java') | ForEach-Object { Join-Path $src ('main/java/link/sharedworld/' + $_) }
$sources += Join-Path $src 'test/java/link/sharedworld/cloud/CloudAuthorityChecks.java'
$sources += Join-Path $src 'main/java/link/sharedworld/cloud/VerifiedCloudSnapshot.java'
& $compiler --release 17 -encoding UTF-8 -d $out @sources
if ($LASTEXITCODE -ne 0) { throw 'Direct-cloud checks did not compile.' }
& $runtime -Xmx128m -cp $out link.sharedworld.cloud.CloudAuthorityChecks
if ($LASTEXITCODE -ne 0) { throw 'Direct-cloud checks failed.' }
