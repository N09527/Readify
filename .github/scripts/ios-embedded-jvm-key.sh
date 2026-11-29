#!/bin/bash
# Computes the GitHub Actions cache key for the embedded OpenJ9 JVM package built by .github/workflows/ios-jvm.yml.
set -euo pipefail
BUILD_VERSION=1
IOS_MIN="${IOS_MIN:-16.0}"
runtime=$(git ls-tree HEAD ios/Vendor/oneechan-runtime | awk '{print $3}')
xcode=$(xcodebuild -version | awk 'NR == 1 { gsub(/ /, ""); print }')
[ -n "$runtime" ] && [ -n "$xcode" ] || { echo "no runtime commit or Xcode version" >&2; exit 1; }
echo "readify-ios-jvm-${BUILD_VERSION}-ios${IOS_MIN}-${runtime}-${xcode}"
