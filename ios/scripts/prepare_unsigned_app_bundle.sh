#!/usr/bin/env bash
set -euo pipefail

APP_STAGE="${1:-}"
if [ -z "$APP_STAGE" ] || [ ! -d "$APP_STAGE" ]; then
  echo "::error::prepare_unsigned_app_bundle.sh requires a valid Readify.app directory path"
  exit 1
fi

echo "==> Normalizing bundle permissions and cleaning metadata in $APP_STAGE..."
chmod -R u+rwX,go+rX "$APP_STAGE"
if [ -f "$APP_STAGE/Readify" ]; then
  chmod 755 "$APP_STAGE/Readify"
fi
xattr -cr "$APP_STAGE" 2>/dev/null || true
find "$APP_STAGE" -name ".DS_Store" -delete

# Flatten privacy-manifest-only SPM resource bundle (ZIPFoundation_ZIPFoundation.bundle)
# so sideloaders (SideStore / AltStore / Sideloadly / zsign / LiveContainer) do not choke
# on a nested .bundle with a foreign CFBundleIdentifier or missing CFBundleVersion.
ZIP_BUNDLE="$APP_STAGE/ZIPFoundation_ZIPFoundation.bundle"
if [ -d "$ZIP_BUNDLE" ]; then
  if [ -f "$ZIP_BUNDLE/PrivacyInfo.xcprivacy" ] && [ ! -f "$APP_STAGE/PrivacyInfo.xcprivacy" ]; then
    cp "$ZIP_BUNDLE/PrivacyInfo.xcprivacy" "$APP_STAGE/PrivacyInfo.xcprivacy"
    chmod 644 "$APP_STAGE/PrivacyInfo.xcprivacy"
  fi
  rm -rf "$ZIP_BUNDLE"
fi

# Ensure any remaining nested *.bundle Info.plist has valid version & namespaced identifier
MAIN_PLIST="$APP_STAGE/Info.plist"
MAIN_BUNDLE_ID=$(/usr/libexec/PlistBuddy -c "Print :CFBundleIdentifier" "$MAIN_PLIST")
MAIN_SHORT_VER=$(/usr/libexec/PlistBuddy -c "Print :CFBundleShortVersionString" "$MAIN_PLIST")
MAIN_BUILD_VER=$(/usr/libexec/PlistBuddy -c "Print :CFBundleVersion" "$MAIN_PLIST")

while IFS= read -r -d '' BUNDLE_DIR; do
  BPLIST="$BUNDLE_DIR/Info.plist"
  if [ -f "$BPLIST" ]; then
    chmod 644 "$BPLIST"
    /usr/libexec/PlistBuddy -c "Set :CFBundleShortVersionString $MAIN_SHORT_VER" "$BPLIST" 2>/dev/null || \
      /usr/libexec/PlistBuddy -c "Add :CFBundleShortVersionString string $MAIN_SHORT_VER" "$BPLIST"
    /usr/libexec/PlistBuddy -c "Set :CFBundleVersion $MAIN_BUILD_VER" "$BPLIST" 2>/dev/null || \
      /usr/libexec/PlistBuddy -c "Add :CFBundleVersion string $MAIN_BUILD_VER" "$BPLIST"
    CUR_BID=$(/usr/libexec/PlistBuddy -c "Print :CFBundleIdentifier" "$BPLIST" 2>/dev/null || true)
    if [ -n "$CUR_BID" ] && [[ "$CUR_BID" != "${MAIN_BUNDLE_ID}."* ]]; then
      SAFE_SUFFIX=$(echo "$CUR_BID" | tr -cd 'A-Za-z0-9.-')
      /usr/libexec/PlistBuddy -c "Set :CFBundleIdentifier ${MAIN_BUNDLE_ID}.${SAFE_SUFFIX}" "$BPLIST"
    fi
  fi
done < <(find "$APP_STAGE" -mindepth 1 -maxdepth 2 -type d -name "*.bundle" -print0)

# Verify zero read-only files remain (e.g. OpenJDK jre/legal 0444 files that break in-place IPA overwrite)
READONLY_COUNT=$(find "$APP_STAGE" -not -perm -u+w | wc -l | tr -d ' ')
if [ "$READONLY_COUNT" != "0" ]; then
  echo "::error::Found $READONLY_COUNT non-writable files inside $APP_STAGE"
  find "$APP_STAGE" -not -perm -u+w
  exit 1
fi

echo "==> Applying clean ad-hoc signature to $APP_STAGE (v${MAIN_SHORT_VER} build ${MAIN_BUILD_VER})..."
rm -rf "$APP_STAGE/_CodeSignature"
codesign --force --sign - "$APP_STAGE"
codesign --verify --strict "$APP_STAGE"
