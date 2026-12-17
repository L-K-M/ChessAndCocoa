#!/bin/bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
cd "$(dirname "$0")/.."
: "${DERIVED_DATA:?Set DERIVED_DATA to an absolute checkout-specific directory}"
[[ "$DERIVED_DATA" = /* ]] || exit 2
case "${1:-device}" in
    device) platform=iosArm64; scheme=ChessAndCocoa; destination="generic/platform=iOS"
        if [[ -n "${DEVICE:-}" ]]; then destination="platform=iOS,id=$DEVICE"; fi ;;
    simulator) platform=iosSimulatorArm64; scheme=ChessAndCocoa; destination="generic/platform=iOS Simulator" ;;
    test) platform=macosArm64; scheme=GameTests; destination="platform=macOS,arch=arm64" ;;
    *) echo 'Usage: ios/build.sh [device|simulator|test] [xcodebuild options]' >&2; exit 2 ;;
esac
if (( $# )); then shift; fi
scripts/fetch-nnue.sh
./gradlew -p ios/core -Poutput="$DERIVED_DATA/core" "linkDebugFramework$(tr '[:lower:]' '[:upper:]' <<< "${platform:0:1}")${platform:1}"
ios/assets.sh
xcodegen generate --spec ios/project.yml
xcodebuild -project ios/ChessAndCocoa.xcodeproj -scheme "$scheme" -configuration Debug \
    -destination "$destination" -derivedDataPath "$DERIVED_DATA" \
    CORE_DIR="$DERIVED_DATA/core/bin/$platform/debugFramework" "$@" build
if [[ "$scheme" = GameTests ]]; then
    "$DERIVED_DATA/Build/Products/Debug/GameTests" "$DERIVED_DATA"
fi
