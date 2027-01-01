#!/usr/bin/env bash
set -euo pipefail
mkdir -p assets/vm build/cache
cache="$PWD/build/cache"
while read -r hash file; do
  case "$file" in
    linux.bin) url=https://i.copy.sh/buildroot-bzimage68.bin ;;
    *.bin) url="https://copy.sh/v86/bios/$file" ;;
    v.tgz) url=https://registry.npmjs.org/v86/-/v86-0.5.553.tgz ;;
    *.apk) url="https://dl-cdn.alpinelinux.org/alpine/v3.21/main/x86/$file" ;;
    *) exit 1 ;;
  esac
  dst="$cache/$file"
  if ! echo "$hash  $dst" | sha256sum -c --status; then
    curl -fsSL --retry 3 "$url" -o "$dst"
    echo "$hash  $dst" | sha256sum -c -
  fi
done < tools/sources.sha256
cp "$cache"/*.bin assets/vm
tar -xzf "$cache/v.tgz" -C "$cache"
cp "$cache"/package/build/{libv86.js,v86.wasm} assets/vm/
cp "$cache/package/LICENSE" assets/vm/v86.txt
root=$(mktemp -d)
trap 'rm -rf "$root"' EXIT
while read -r hash file; do
  [[ $file == *.apk ]] || continue
  f="$cache/$file"
  tar --warning=no-unknown-keyword -xzf "$f" -C "$root" --exclude='.*'
done < tools/sources.sha256
python3 tools/initrd.py "$root"
