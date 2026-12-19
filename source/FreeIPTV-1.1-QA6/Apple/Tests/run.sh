#!/bin/zsh
set -eu
cd "$(dirname "$0")/.."
mkdir -p output
sed -n '/^enum Capture {/,/^}/p' Sources/Recording.swift > output/Capture.swift
sed -n '/^enum Feed {/,/^}/p' Sources/Notices.swift > output/Feed.swift
sed -i '' '1i\
import Foundation
' output/Capture.swift
sed -i '' '1i\
import Foundation\
import CryptoKit
' output/Feed.swift
core=(Sources/Catalog.swift Sources/Provider.swift Sources/Guide.swift Sources/AndroidImport.swift Sources/Library.swift Sources/Legacy.swift)
xcrun swiftc Sources/Catalog.swift Sources/Provider.swift Tests/Check.swift -o output/checkCatalog
output/checkCatalog
xcrun swiftc "$core[@]" Tests/LibraryCheck.swift -o output/checkLibrary
output/checkLibrary
xcrun swiftc "$core[@]" output/{Capture,Feed}.swift Tests/Integration.swift -o output/integration
python3 Tests/mock.py
