#!/usr/bin/env bash
# Проверка содержимого DEB/RPM без установки в систему. Вызывается упаковкой и Linux CI.
# Использование: scripts/check-linux-packages.sh <file.deb> <file.rpm> <expected-version> [pro|lite]
set -euo pipefail

DEB="$1"
RPM="$2"
EXPECTED="${3:-}"
EDITION="${4:-pro}"
case "$EDITION" in
  pro)  PKG="hydra-vpn";      LAUNCHER="Hydra" ;;
  lite) PKG="hydra-vpn-lite"; LAUNCHER="HydraLite" ;;
  *) echo "Неизвестное издание: $EDITION (ожидается pro или lite)" >&2; exit 2 ;;
esac
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
fail() { echo "::error::$*" >&2; exit 1; }

[[ -f "$DEB" && -f "$RPM" ]] || fail "DEB/RPM не найдены"
command -v dpkg-deb >/dev/null || fail "нужен dpkg-deb"
command -v rpm >/dev/null || fail "нужен rpm"

check_desktop() {
  local file="$1" root="$2"
  local desktop="$root/usr/share/applications/$PKG.desktop"
  local icon="$root/usr/share/icons/hicolor/512x512/apps/$PKG.png"
  local launcher="$root/opt/$PKG/bin/$LAUNCHER"
  local res="$root/opt/$PKG/lib/app/resources"
  [[ -f "$desktop" ]] || fail "в $file нет /usr/share/applications/$PKG.desktop"
  [[ -f "$icon" ]] || fail "в $file нет системного значка $PKG"
  [[ -x "$launcher" ]] || fail "в $file нет исполняемого /opt/$PKG/bin/$LAUNCHER"
  grep -Fx "Exec=/opt/$PKG/bin/$LAUNCHER" "$desktop" >/dev/null || fail "$file: неправильный Exec в ярлыке"
  grep -Fx "Icon=$PKG" "$desktop" >/dev/null || fail "$file: неправильный Icon в ярлыке"
  grep -Fx 'Terminal=false' "$desktop" >/dev/null || fail "$file: ярлык запускается в терминале"
  [[ -f "$root/usr/share/applications/$PKG-uninstall.desktop" ]] || fail "missing uninstaller .desktop"
  grep -Fx "Exec=/opt/$PKG/bin/$LAUNCHER --uninstall" "$root/usr/share/applications/$PKG-uninstall.desktop" >/dev/null || fail "uninstaller .desktop: wrong Exec"
  for bin in sing-box xray openflux olcrtc ciadpi spoofdpi trusttunnel wdtt slipstream-client; do
    [[ -x "$res/$bin" ]] || fail "$file: $bin отсутствует или не исполняем"
  done
  [[ -f "$res/LICENSE-trusttunnel" ]] || fail "$file: нет LICENSE-trusttunnel"
  [[ -f "$res/LICENSE-wdtt" ]] || fail "$file: нет LICENSE-wdtt"
  # 0.8.6: лицензии клиента Slipstream (Apache-2.0 + LGPL-3.0 SPCDNS; бинарник есть только в Linux-пакетах x64/arm64).
  [[ -f "$res/LICENSE-slipstream" ]] || fail "$file: нет LICENSE-slipstream"
  # Ровно два системных ярлыка: приложение и его деинсталлятор; лишний - остаток старых пакетов ($PKG-$LAUNCHER.desktop).
  local count; count="$(find "$root/usr/share/applications" -maxdepth 1 -type f -name '*.desktop' | wc -l)"
  [[ "$count" -eq 2 ]] || fail "$file: в /usr/share/applications $count ярлыков, ожидалось два"
  [[ ! -f "$root/usr/share/applications/$PKG-$LAUNCHER.desktop" ]] || fail "$file: остался ярлык $PKG-$LAUNCHER.desktop от jpackage"
  [[ ! -e "$root/opt/$PKG/lib/$PKG-$LAUNCHER.desktop" ]] || fail "$file: в payload остался /opt/$PKG/lib/$PKG-$LAUNCHER.desktop"
  [[ ! -e "$root/opt/$PKG/lib/$LAUNCHER.png" ]] || fail "$file: в payload остался /opt/$PKG/lib/$LAUNCHER.png"
}

mkdir -p "$WORK/deb" "$WORK/rpm"
dpkg-deb -x "$DEB" "$WORK/deb"
rpm -qpl "$RPM" | grep -Fx "/usr/share/applications/$PKG.desktop" >/dev/null \
  || fail "в RPM нет системного .desktop"
deb_abs="$(cd "$(dirname "$DEB")" && pwd)/$(basename "$DEB")"
rpm_abs="$(cd "$(dirname "$RPM")" && pwd)/$(basename "$RPM")"
DEB="$deb_abs"
RPM="$rpm_abs"
if command -v rpm2cpio >/dev/null && command -v cpio >/dev/null; then
  (cd "$WORK/rpm" && rpm2cpio "$RPM" | cpio -idm --quiet)
else
  fail "для распаковки RPM нужны rpm2cpio и cpio (пакет cpio в Ubuntu)"
fi
check_desktop "$DEB" "$WORK/deb"
check_desktop "$RPM" "$WORK/rpm"

if [[ -n "$EXPECTED" ]]; then
  deb_version="$(dpkg-deb -f "$DEB" Version)"
  rpm_version="$(rpm -qp --qf '%{VERSION}-%{RELEASE}' "$RPM")"
  [[ "$deb_version" == "$EXPECTED-1" ]] || fail "версия DEB $deb_version, ожидалась $EXPECTED-1"
  [[ "$rpm_version" == "$EXPECTED-1" ]] || fail "версия RPM $rpm_version, ожидалась $EXPECTED-1"
fi

# Ни установка, ни удаление не должны зависеть от xdg-desktop-menu/xdg-utils.
mkdir -p "$WORK/control"
dpkg-deb -e "$DEB" "$WORK/control"
! grep -R -E 'xdg-(desktop-menu|utils)' "$WORK/control" >/dev/null || fail "DEB сохранил зависимость от xdg-utils"
! rpm -qpR "$RPM" | grep -E 'xdg-(desktop-menu|utils)' >/dev/null || fail "RPM сохранил зависимость от xdg-utils"
! rpm -qp --scripts "$RPM" | grep 'xdg-desktop-menu' >/dev/null || fail "RPM сохранил xdg-desktop-menu в scriptlet"
! rpm -qpl "$RPM" | grep -Fx '/' >/dev/null || fail "RPM ошибочно включает корневой каталог /"

printf 'DEB/RPM: ярлык, значок, launcher, ядра и версии — OK\n'
