# FreeIPTV 1.1 — QA6 source snapshot
- Apple iOS/iPadOS production source: build 14, uploaded to internal TestFlight on 2026-12-19.
- Android and Android TV: QA6 source snapshot; not a new store release.
- Mac, Samsung and Web: staged QA6 source, not deployed by this commit.
- Existing site at repository root is unchanged.

For builds: supply authorized Firebase configuration in Apple/Mobile.plist and Apple/TV.plist, and Android/app/google-services.json. Restore VLC frameworks via Apple/Tools/frameworks.py according to the project instructions. Use local signing credentials; none are included. Test code is included, but private and media test fixtures, local device data, signing material, build outputs and deployment logs are excluded. The snapshot is not a turnkey signed package.
