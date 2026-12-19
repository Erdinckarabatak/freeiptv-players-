#!/bin/zsh
set -euo pipefail
cd "${0:A:h}/.."
if [[ "${1:-sim}" == "archive" ]]; then
  [[ -n "${FREEIPTV_API_KEY:-}" && ( "${FREEIPTV_DATABASE:-}" == https://*.firebaseio.com || "${FREEIPTV_DATABASE:-}" == https://*.firebasedatabase.app ) ]] || { echo "Firebase yapılandırması eksik."; exit 2; }
  unset SIMULATOR_FIXTURES SYNC_LAB
fi
python3 Tools/generate.py
mkdir -p output
xcrun swiftc Sources/Catalog.swift Sources/Provider.swift Tests/Check.swift -o output/catalogTest
./output/catalogTest
for type in ios tv; do
  if [[ "$type" == "ios" ]]; then scheme=FreeIPTV; platform="iOS"; else scheme=FreeIPTVTV; platform="tvOS"; fi
  if [[ "${1:-sim}" == "archive" ]]; then
    extra=(-allowProvisioningUpdates)
    if [[ "$type" == "tv" ]]; then extra=(CODE_SIGNING_ALLOWED=NO); fi
    # The tvOS distribution profile is applied during export without a development device.
    xcodebuild -project FreeIPTV.xcodeproj -scheme "$scheme" -configuration Release -destination "generic/platform=$platform" -derivedDataPath "output/${type}arch" -archivePath "output/$scheme.xcarchive" -jobs 3 archive "${extra[@]}" > "output/$type-archive.log" 2>&1 || { tail -20 "output/$type-archive.log"; exit 1; }
  else
    xcodebuild -project FreeIPTV.xcodeproj -scheme "$scheme" -configuration Debug -destination "generic/platform=$platform Simulator" -derivedDataPath "output/$type" -jobs 3 build > "output/$type.log" 2>&1 || { tail -20 "output/$type.log"; exit 1; }
  fi
  echo "$type ${1:-sim} succeeded"
done
