#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
out=build/shared-core
src=packages/fabric/src
mkdir -p "$out"
javac --release 17 -encoding UTF-8 -d "$out" \
  "$src/main/java/link/sharedworld/api/SharedWorldModels.java" \
  "$src/main/java/link/sharedworld/sync/LocalWorldHasher.java" \
  "$src/main/java/link/sharedworld/sync/PreparedWorldFile.java" \
  "$src/main/java/link/sharedworld/sync/WorldFilePaths.java" \
  "$src/main/java/link/sharedworld/sync/DownloadPlanPaths.java" \
  "$src/main/java/link/sharedworld/sync/SharedWorldPack.java" \
  "$src/main/java/link/sharedworld/compat/CompatibilityProfile.java" \
  "$src/main/java/link/sharedworld/compat/ConfigFingerprints.java" \
  "$src/test/java/link/sharedworld/sync/WorldSyncSecurityChecks.java" \
  "$src/test/java/link/sharedworld/compat/CompatibilityChecks.java"
java -Xmx128m -cp "$out" link.sharedworld.sync.WorldSyncSecurityChecks
java -Xmx128m -cp "$out" link.sharedworld.compat.CompatibilityChecks
javac --release 17 -encoding UTF-8 -cp "$out" -d "$out" \
  "$src/main/java/link/sharedworld/cloud/CloudControl.java" \
  "$src/main/java/link/sharedworld/cloud/VerifiedCloudSnapshot.java" \
  "$src/main/java/link/sharedworld/cloud/CloudControlCodec.java" \
  "$src/main/java/link/sharedworld/cloud/ConditionalCloudStore.java" \
  "$src/main/java/link/sharedworld/cloud/CloudLeaseClient.java" \
  "$src/main/java/link/sharedworld/cloud/ConditionalWriteProbe.java" \
  "$src/main/java/link/sharedworld/cloud/CompatibilityFingerprint.java" \
  "$src/test/java/link/sharedworld/cloud/CloudAuthorityChecks.java"
java -Xmx128m -cp "$out" link.sharedworld.cloud.CloudAuthorityChecks
