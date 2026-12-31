#!/usr/bin/env bash
# Реальная установка собранного DEB/RPM в Ubuntu CI: чистая установка → ярлык → запуск → обновление.
# Не заменяет проверку на Simply Linux, но воспроизводит путь системного пакетного менеджера.
# Использование: scripts/test-linux-install.sh deb|rpm [pro|lite]
set -euo pipefail
cd "$(dirname "$0")/.."
TYPE="${1:-}"
[[ "$TYPE" == deb || "$TYPE" == rpm ]] || { echo "Использование: $0 deb|rpm [pro|lite]" >&2; exit 2; }
EDITION="${2:-${HYDRA_EDITION:-pro}}"
case "$EDITION" in
  pro)  PKG="hydra-vpn";      LAUNCHER="Hydra";      APP="Hydra" ;;
  lite) PKG="hydra-vpn-lite"; LAUNCHER="HydraLite";  APP="Hydra Lite" ;;
  *) echo "Неизвестное издание: $EDITION (ожидается pro или lite)" >&2; exit 2 ;;
esac
[[ "${EUID:-$(id -u)}" == 0 ]] || SUDO=sudo
SUDO="${SUDO:-}"

prefix="Hydra"; [[ "$EDITION" == lite ]] && prefix="HydraLite"
package="$(find dist -maxdepth 1 -name "$prefix-desktop-*-linux-*.$TYPE" -print -quit)"
[[ -n "$package" ]] || { echo "Пакет .$TYPE для $EDITION не найден в dist/" >&2; exit 1; }
package="$(realpath "$package")"

install_pkg() {
  if [[ "$TYPE" == deb ]]; then
    $SUDO env DEBIAN_FRONTEND=noninteractive apt-get install -y -q "$1"
  else
    $SUDO rpm -Uvh --replacepkgs "$1"
  fi
}
remove_pkg() {
  if [[ "$TYPE" == deb ]]; then $SUDO apt-get remove -y -q "$PKG"; else $SUDO rpm -e "$PKG"; fi
}

smoke() {
  local stage="$1" home log pid
  home="$(mktemp -d)"; log="$(mktemp)"
  HOME="$home" XDG_CONFIG_HOME="$home/.config" setsid xvfb-run -a "/opt/$PKG/bin/$LAUNCHER" >"$log" 2>&1 & pid=$!
  sleep 20
  if ! kill -0 "$pid" 2>/dev/null; then cat "$log"; echo "$APP не запустилась после $stage" >&2; exit 1; fi
  # xvfb-run, приложение и её Java-процесс должны завершиться до удаления временного HOME.
  kill -TERM -- "-$pid" 2>/dev/null || true
  for _ in {1..50}; do
    kill -0 -- "-$pid" 2>/dev/null || break
    sleep 0.1
  done
  kill -KILL -- "-$pid" 2>/dev/null || true
  wait "$pid" 2>/dev/null || true
  grep -iE 'exception|error' "$log" | head -5 || true
  rm -rf "$home" "$log"
}
check_shortcut() {
  test -f "/usr/share/applications/$PKG.desktop"
  test -f "/usr/share/icons/hicolor/512x512/apps/$PKG.png"
  grep -Fx "Exec=/opt/$PKG/bin/$LAUNCHER" "/usr/share/applications/$PKG.desktop" >/dev/null
}

trap 'remove_pkg >/dev/null 2>&1 || true' EXIT
install_pkg "$package"
check_shortcut
smoke "чистой установки $TYPE"
install_pkg "$package"
check_shortcut
smoke "обновления $TYPE"
remove_pkg
trap - EXIT
! test -e "/usr/share/applications/$PKG.desktop" || { echo "Ярлык остался после удаления" >&2; exit 1; }
! test -e "/usr/share/icons/hicolor/512x512/apps/$PKG.png" || { echo "Значок остался после удаления" >&2; exit 1; }
echo "$TYPE ($EDITION): чистая установка, обновление, запуск и удаление ярлыка — OK"
