#!/bin/sh
# Offline launcher compatibility. The tools below are bundled in the guest image.
packages='python python3 nodejs git bash make sqlite lua quickjs'
resolve() {
 case "$1" in
  python|python3) echo python3 ;;
  node|nodejs) echo node ;;
  sqlite|sqlite3) echo sqlite3 ;;
  lua) echo lua5.4 ;;
  quickjs) echo qjs ;;
  git|make|bash) echo "$1" ;;
  *) return 1 ;;
 esac
}
case "${1:-list}" in
 list|list-installed|search|help)
  printf 'Slate: встроенный офлайн-каталог (загрузка из сети отключена)\n%s\n' "$packages"
  ;;
 install)
  shift; [ "$#" -gt 0 ] || { echo 'Укажи название пакета'; exit 2; }
  for package; do
    command_name=$(resolve "$package") && command -v "$command_name" >/dev/null || {
      printf '%s: нет в офлайн-комплекте Slate.\n' "$package"; exit 1;
    }
    printf '%s: уже установлен (%s).\n' "$package" "$(command -v "$command_name")"
  done
  ;;
 *) echo 'Доступны pkg list и pkg install <пакет>; внешние репозитории не подключены.';exit 2 ;;
esac
