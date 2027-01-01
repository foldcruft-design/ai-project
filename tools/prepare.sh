#!/usr/bin/env bash
set -euo pipefail
mkdir -p assets/vm build/cache
cache="$PWD/build/cache"
while read -r hash file; do
  case "$file" in
    linux.bin) url=https://i.copy.sh/buildroot-bzimage68.bin ;;
    *.bin) url="https://copy.sh/v86/bios/$file" ;;
    v.tgz) url=https://registry.npmjs.org/v86/-/v86-0.5.553.tgz ;;
    quickjs-*.apk) url="https://dl-cdn.alpinelinux.org/alpine/v3.21/community/x86/$file" ;;
    cm.tgz) url=https://registry.npmjs.org/codemirror/-/codemirror-5.65.18.tgz ;;
    manrope.tgz) url=https://registry.npmjs.org/@fontsource-variable/manrope/-/manrope-6.0.0.tgz ;;
    jetbrains-mono.tgz) url=https://registry.npmjs.org/@fontsource-variable/jetbrains-mono/-/jetbrains-mono-6.0.2.tgz ;;
    libstdc++-*.apk) url="https://dl-cdn.alpinelinux.org/alpine/v3.21/main/x86/${file//+/%2B}" ;;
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
mkdir -p "$root/usr/bin"
install -m 755 tools/pkg.sh "$root/usr/bin/pkg"
python3 tools/initrd.py "$root"
vendor=assets/vm
for font in manrope jetbrains-mono; do
  for subset in latin cyrillic; do
    tar -xOzf "$cache/$font.tgz" "package/files/$font-$subset-wght-normal.woff2" > "$vendor/$font-$subset.woff2"
  done
  tar -xOzf "$cache/$font.tgz" package/LICENSE > "$vendor/$font.LICENSE"
done
mkdir -p "$cache/cm"
tar -xzf "$cache/cm.tgz" -C "$cache/cm"
cm="$cache/cm/package"
cp "$cm/LICENSE" "$vendor/codemirror.LICENSE"
cp "$cm/lib/codemirror.css" "$vendor/"
cat "$cm/lib/codemirror.js" > "$vendor/editor.js"
for part in mode/{python/python,xml/xml,javascript/javascript,css/css,htmlmixed/htmlmixed,shell/shell,sql/sql,lua/lua,markdown/markdown} addon/{edit/closebrackets,edit/matchbrackets,selection/active-line,search/searchcursor}; do
  printf '\n;\n' >> "$vendor/editor.js"
  cat "$cm/$part.js" >> "$vendor/editor.js"
done
