#!/bin/bash
# Makes ios/Vendor/oneechan-runtime/build/embedded self-contained for Readify's Xcode build.
set -euo pipefail
R="$GITHUB_WORKSPACE/ios/Vendor/oneechan-runtime"
OUT="$R/build/embedded"
for p in iphoneos iphonesimulator; do
  mkdir -p "$OUT/lib/$p"
  cp "$R/jvm-ios/work/openj9-ios/$p/prelinked/libopenj9.a" "$OUT/lib/$p/"
done
sed -E -i '' 's#-force_load [^ ]*/openj9-ios/(iphoneos|iphonesimulator)/prelinked/libopenj9\.a#-force_load $(SRCROOT)/Vendor/oneechan-runtime/build/embedded/lib/\1/libopenj9.a#' "$OUT/jvm.xcconfig"
grep -q 'build/embedded/lib/iphoneos/libopenj9.a' "$OUT/jvm.xcconfig"
grep -q 'build/embedded/lib/iphonesimulator/libopenj9.a' "$OUT/jvm.xcconfig"
cat > "$OUT/readify-jvm.xcconfig" <<'XC'
// Written by .github/scripts/ios-jvm-prepare.sh: builds Readify with the embedded OpenJ9 Java VM.
BM_JVM_DEFINITIONS = BM_HAS_JVM=1
DEAD_CODE_STRIPPING = NO
XC
cat "$OUT/jvm.xcconfig"
du -sh "$OUT"/*
