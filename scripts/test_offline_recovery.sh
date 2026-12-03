#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."

# Gradle/SDK and build dependencies must already be installed. Gradle's wrapper may
# bootstrap itself before --offline, so fail early if its pinned distribution is absent.
gradle_home="${GRADLE_USER_HOME:-$HOME/.gradle}"
distribution="$(sed -nE 's@^distributionUrl=.*[/](gradle-[^/]+)\.zip$@\1@p' gradle/wrapper/gradle-wrapper.properties)"
shopt -s nullglob
launchers=("$gradle_home/wrapper/dists/$distribution/"*/"${distribution%-bin}/bin/gradle")
if [[ -z "$distribution" ]] || (( ${#launchers[@]} != 1 )) || [[ ! -x "${launchers[0]}" ]]; then
  printf '%s\n' 'The pinned Gradle distribution is not cached; prepare Gradle and Android dependencies before an offline run.' >&2
  exit 2
fi
exec "${launchers[0]}" --offline --no-daemon :app:testAdminDebugUnitTest \
  --tests '*OfflineRecoveryPolicyTest' \
  --tests '*AgentOfflineRecoveryReplayTest' \
  --tests '*TeamOfflineRecoveryReplayTest'
