#!/bin/bash
# Packages the complete corresponding source code of the embedded extension runtime shipped in Readify's iOS IPA:
#   Readify-TAG-source-openjdk.tar.xz           OpenJDK 21 class library & build system (GPL-2.0 with Classpath Exception)
#   Readify-TAG-source-openj9.tar.xz            Eclipse OpenJ9 (Apache-2.0)
#   Readify-TAG-source-omr.tar.xz               Eclipse OMR (Apache-2.0)
#   Readify-TAG-source-oneechan-runtime.tar.xz  Oneechan runtime + Suwayomi-Server (MPL-2.0)
#   Readify-TAG-source-index.txt                Archive manifest & exact commit SHAs
set -euo pipefail

tag="$1"
out="$2"
runtime=ios/Vendor/oneechan-runtime
fetch="$runtime/jvm-ios/fetch-openj9.sh"
[ -f "$fetch" ] && [ -f "$runtime/extension-host/vendor/suwayomi/LICENSE" ] || {
  echo "::error title=Runtime sources::the runtime and its submodules are not checked out"; exit 1; }
mkdir -p "$out"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

repo() { sed -n "s/^$1_REPO=\(https:[^ ]*\)$/\1/p" "$fetch"; }
commit() { sed -n "s/^$1_COMMIT=\"\${$1_COMMIT:-\([0-9a-f]\{40\}\)}\".*/\1/p" "$fetch"; }

index="$out/Readify-$tag-source-index.txt"
runtime_commit=$(git ls-tree HEAD "$runtime" | awk '{print $3}')
suwayomi_commit=$(git -C "$runtime" ls-tree HEAD extension-host/vendor/suwayomi | awk '{print $3}')
{
  echo "Source code of the extension runtime in Readify-$tag-ios-unsigned.ipa"
  echo
  echo "The IPA contains the embedded Java VM that runs the extension host: Eclipse OpenJ9 and Eclipse OMR (used under"
  echo "the Apache License 2.0) with the OpenJDK class library (GPL-2.0 with the Classpath Exception), built by the"
  echo "Oneechan runtime's jvm-ios scripts (MPL-2.0), and the extension host jar built from the Oneechan runtime and"
  echo "Suwayomi-Server (MPL-2.0). These archives hold their source code at the commits used for this release."
  echo "How they are built: oneechan-runtime/jvm-ios/README.md; the patches applied: oneechan-runtime/jvm-ios/patches."
  echo
} > "$index"

archive() {
  local name="$1" url="$2" sha="$3" file="$out/Readify-$tag-source-$1.tar.xz"
  [ -n "$url" ] && [ -n "$sha" ] || { echo "::error title=Runtime sources::no repository or commit for $name in $fetch"; exit 1; }
  git init -q "$work/$name"
  git -C "$work/$name" fetch -q --depth 1 "$url" "$sha"
  [ "$(git -C "$work/$name" rev-parse FETCH_HEAD)" = "$sha" ] || { echo "::error title=Runtime sources::$url did not give $sha"; exit 1; }
  git -C "$work/$name" archive --format=tar --prefix="$name/" FETCH_HEAD | xz -T0 -6 > "$file"
  rm -rf "${work:?}/$name"
  echo "$(basename "$file"): ${url%.git} at commit $sha" >> "$index"
}

archive openjdk "$(repo JDK)" "$(commit JDK)"
archive openj9 "$(repo OPENJ9)" "$(commit OPENJ9)"
archive omr "$(repo OMR)" "$(commit OMR)"

[ "$(git -C "$runtime" rev-parse HEAD)" = "$runtime_commit" ] \
  && [ "$(git -C "$runtime/extension-host/vendor/suwayomi" rev-parse HEAD)" = "$suwayomi_commit" ] || {
  echo "::error title=Runtime sources::the runtime or Suwayomi-Server is not checked out at its submodule commit"; exit 1; }
git -C "$runtime" archive --format=tar --prefix=oneechan-runtime/ HEAD > "$work/runtime.tar"
git -C "$runtime/extension-host/vendor/suwayomi" archive --format=tar \
  --prefix=oneechan-runtime/extension-host/vendor/suwayomi/ HEAD > "$work/suwayomi.tar"
tar --concatenate --file="$work/runtime.tar" "$work/suwayomi.tar"
xz -T0 -6 < "$work/runtime.tar" > "$out/Readify-$tag-source-oneechan-runtime.tar.xz"
{
  echo "Readify-$tag-source-oneechan-runtime.tar.xz: https://github.com/leros1337/oneechan-runtime at commit $runtime_commit,"
  echo "  with extension-host/vendor/suwayomi = https://github.com/Suwayomi/Suwayomi-Server at commit $suwayomi_commit"
} >> "$index"

for f in "$out"/Readify-"$tag"-source-*.tar.xz; do
  echo "::notice title=Runtime sources::$(basename "$f") $(du -h "$f" | cut -f1)"
done
cat "$index"
