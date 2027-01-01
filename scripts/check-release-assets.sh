#!/usr/bin/env bash
# Проверяет ГОТОВЫЕ release-артефакты, а не исходники или промежуточный app-image.
# Использование: scripts/check-release-assets.sh <windows-x64|linux-x64|linux-arm64|macos-arm64|macos-x64|classic|ios|ios-lite> <version> <assets-dir> [pro|lite]
set -euo pipefail

KIND="${1:?target}"
VERSION="${2:?version}"
DIR="${3:?assets directory}"
EDITION="${4:-pro}"
case "$EDITION" in
  pro)  PREFIX="Hydra";     APP="Hydra";      PKG="hydra-vpn";      BUNDLE="Hydra.app" ;;
  lite) PREFIX="HydraLite"; APP="HydraLite";  PKG="hydra-vpn-lite"; BUNDLE="HydraLite.app" ;;
  *) echo "Неизвестное издание: $EDITION (ожидается pro или lite)" >&2; exit 2 ;;
esac
DIR="$(cd "$DIR" && pwd)"
WORK="$(mktemp -d)"
HYDRA_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MOUNT=""
cleanup() {
  if [[ -n "$MOUNT" ]]; then hdiutil detach "$MOUNT" >/dev/null 2>&1 || true; fi
  rm -rf "$WORK"
}
trap cleanup EXIT
fail() { echo "::error::$*" >&2; exit 1; }
need() { command -v "$1" >/dev/null 2>&1 || fail "для проверки $KIND нужен $1"; }

# Распаковка zip в каталог. unzip есть не на каждом раннере: в Git для Windows его нет, и из образа
# windows-2025-vs2026 (20261207.335) он тоже пропал (0.8.6-a, run 49084198302). Без unzip остаётся
# запасной вариант для Windows — bsdtar из System32 (часть системы: Windows 10 1803+, Server 2019+);
# GNU tar из Git Bash zip не читает. Это нативная программа — пути ей нужны в Windows-формате.
extract_zip() { # <zip> <каталог>
  local archive="$1" dest="$2" os bsdtar
  if command -v unzip >/dev/null 2>&1; then
    unzip -q "$archive" -d "$dest"
    return
  fi
  os="$(uname -s)"
  [[ "$os" == MINGW* || "$os" == MSYS* || "$os" == CYGWIN* ]] || fail "для проверки $KIND нужен unzip"
  bsdtar="$(cygpath -u "${SYSTEMROOT:-${SystemRoot:-}}/System32/tar.exe" 2>/dev/null || true)"
  [[ -n "$bsdtar" && -x "$bsdtar" ]] || fail "для проверки $KIND нужен unzip или tar.exe из System32"
  mkdir -p "$dest"
  "$bsdtar" -xf "$(cygpath -w "$archive")" -C "$(cygpath -w "$dest")"
}

assert_arch() {
  local file="$1" expected="$2" actual
  actual="$(file -b "$file")"
  grep -qE "$expected" <<<"$actual" || fail "$file: неправильная архитектура ($actual; ожидалось $expected)"
}

assert_cores() {
  local root="$1" suffix="$2" expected="$3" core path
  for core in sing-box xray openflux olcrtc ciadpi spoofdpi trusttunnel wdtt; do
    path="$root/$core$suffix"
    [[ -f "$path" ]] || fail "в готовом пакете нет $path"
    assert_arch "$path" "$expected"
    if [[ ( "$core" == trusttunnel || "$core" == wdtt ) && "$suffix" != .exe ]]; then
      [[ -x "$path" ]] || fail "$path не исполняемый"
    fi
  done
  [[ -d "$root/geo/geoip" ]] || fail "в готовом пакете нет $root/geo/geoip"
  # 0.8.6: GPL-3.0 для клиента WDTT.
  [[ -f "$root/LICENSE-wdtt" ]] || fail "в готовом пакете нет $root/LICENSE-wdtt"
  assert_zapret2 "$root" "$suffix" "$expected"
}

# slipstream-client (0.8.6): готовый бинарь релиза апстрима (Apache-2.0). Обязателен только в Linux-пакетах
# (x86_64/arm64 — единственные сборки апстрима); проверяется в check_linux.
assert_slipstream() {
  local root="$1" expected="$2"
  [[ -x "$root/slipstream-client" ]] || fail "$root/slipstream-client не исполняемый"
  assert_arch "$root/slipstream-client" "$expected"
  [[ -f "$root/LICENSE-slipstream" ]] || fail "в пакете нет $root/LICENSE-slipstream (клиент Slipstream без текста лицензии)"
}

# Пакетные движки (0.8.6 zapret2, 0.8.6-b2 zapret): winws2.exe / winws.exe ищут cygwin1.dll, WinDivert.dll и свои
# данные (lua/, files/fake/) рядом с собой; входят только в Windows-пакеты.
assert_zapret2() {
  local root="$1" suffix="$2" expected="$3" f
  [[ "$suffix" == .exe ]] || return 0
  for f in winws2.exe cygwin1.dll WinDivert.dll lua/zapret-lib.lua lua/zapret-antidpi.lua LICENSE-zapret2.txt \
           NOTICE-WinDivert-Cygwin.txt LGPL-3.0.txt GPL-3.0.txt GPL-2.0.txt; do
    [[ -f "$root/zapret2/$f" ]] || fail "в готовом пакете нет $root/zapret2/$f"
  done
  [[ -f "$root/zapret2/WinDivert64.sys" || -f "$root/zapret2/WinDivert32.sys" ]] || fail "в $root/zapret2 нет драйвера WinDivert"
  assert_arch "$root/zapret2/winws2.exe" "$expected"
  for f in winws.exe cygwin1.dll WinDivert.dll files/fake/http_iana_org.bin files/fake/quic_initial_facebook_com.bin LICENSE-zapret.txt \
           NOTICE-WinDivert-Cygwin.txt LGPL-3.0.txt GPL-3.0.txt GPL-2.0.txt; do
    [[ -f "$root/zapret/$f" ]] || fail "в готовом пакете нет $root/zapret/$f"
  done
  [[ -f "$root/zapret/WinDivert64.sys" || -f "$root/zapret/WinDivert32.sys" ]] || fail "в $root/zapret нет драйвера WinDivert"
  assert_arch "$root/zapret/winws.exe" "$expected"
}

assert_classic_cores() {
  local root="$1" suffix="$2" expected="$3" core path
  for core in sing-box xray openflux olcrtc ciadpi spoofdpi trusttunnel wdtt; do
    path="$root/$core$suffix"
    [[ -f "$path" ]] || fail "в Classic-пакете нет $path"
    assert_arch "$path" "$expected"
  done
  [[ -f "$root/LICENSE-wdtt" ]] || fail "в Classic-пакете нет $root/LICENSE-wdtt"
  assert_zapret2 "$root" "$suffix" "$expected"
}

find_resources() {
  local root="$1" result
  result="$(find "$root" -type f -name trusttunnel.exe -path '*/app/resources/*' -print -quit)"
  [[ -n "$result" ]] || fail "в $root не найден app/resources/trusttunnel.exe"
  dirname "$result"
}

check_windows() {
  local base="$DIR/$PREFIX-desktop-$VERSION-windows-x64" resources
  need file; need msiexec; need cygpath
  mkdir -p "$WORK/portable"
  extract_zip "$base-portable.zip" "$WORK/portable"
  assert_cores "$WORK/portable/$APP/app/resources" .exe 'PE32\+ executable.*x86-64'
  "$WORK/portable/$APP/app/resources/trusttunnel.exe" --version | grep -qi trusttunnel \
    || fail "portable TrustTunnel не запускается"

  # jpackage-EXE — это стаб, к которому приложен MSI; packageExe пересобирает MSI,
  # поэтому встроенный MSI не совпадает с .msi-ассетом байт-в-байт, и проверять EXE
  # надо по его собственному payload. 7z не понимает такую обёртку: разворачивает
  # встроенный MSI в безымянные потоки без app/ (run 46932769648). Вырезаем
  # встроенный MSI по магии OLE-заголовка и ставим административно, как и ассет.
  local exe_msi off
  exe_msi="$WORK/exe-embedded.msi"
  off="$(LC_ALL=C grep -aobm1 $'\xd0\xcf\x11\xe0\xa1\xb1\x1a\xe1' "$base.exe" | cut -d: -f1)"
  [[ -n "$off" ]] || fail "в $base.exe не найден встроенный MSI (OLE-магия)"
  tail -c +"$((off + 1))" "$base.exe" > "$exe_msi"
  mkdir -p "$WORK/exe"
  msiexec //a "$(cygpath -w "$exe_msi")" //qn TARGETDIR="$(cygpath -w "$WORK/exe")" \
    || fail "не удалось распаковать встроенный MSI из $base.exe"
  resources="$(find_resources "$WORK/exe")"
  assert_cores "$resources" .exe 'PE32\+ executable.*x86-64'

  mkdir -p "$WORK/msi"
  msiexec //a "$(cygpath -w "$base.msi")" //qn TARGETDIR="$(cygpath -w "$WORK/msi")" \
    || fail "не удалось распаковать MSI"
  resources="$(find_resources "$WORK/msi")"
  assert_cores "$resources" .exe 'PE32\+ executable.*x86-64'
  echo "Windows x64 MSI/EXE/portable: все ядра и TrustTunnel — OK"
}

check_linux() {
  # bash 5.x (Linux-раннеры) раскрывает все слова одного local ДО присваивания:
  # $arch в том же операторе не установлен ("arch: unbound variable", run 46932769648).
  # На macOS (bash 3.2) паттерн прощался. Делим на два оператора.
  local arch="$1" expected="$2" root
  local base="$DIR/$PREFIX-desktop-$VERSION-linux-$arch"
  need dpkg-deb; need rpm2cpio; need cpio; need file
  mkdir -p "$WORK/deb" "$WORK/rpm" "$WORK/tar" "$WORK/appimage"
  # 0.8.6: в Linux-пакетах клиент Slipstream обязателен.
  cores() { assert_cores "$1" "" "$expected"; assert_slipstream "$1" "$expected"; }
  dpkg-deb -x "$base.deb" "$WORK/deb"
  cores "$WORK/deb/opt/$PKG/lib/app/resources"
  (cd "$WORK/rpm" && rpm2cpio "$base.rpm" | cpio -idm --quiet)
  cores "$WORK/rpm/opt/$PKG/lib/app/resources"
  tar -xzf "$base.tar.gz" -C "$WORK/tar"
  cores "$WORK/tar/$APP/lib/app/resources"
  chmod +x "$base.AppImage"
  (cd "$WORK/appimage" && "$base.AppImage" --appimage-extract >/dev/null)
  root="$WORK/appimage/squashfs-root/$APP/lib/app/resources"
  cores "$root"
  "$root/trusttunnel" --version | grep -qi trusttunnel || fail "AppImage TrustTunnel не запускается"
  echo "Linux $arch DEB/RPM/tar.gz/AppImage: все ядра, TrustTunnel и клиент Slipstream — OK"
}

check_macos() {
  # тот же local-паттерн, что и в check_linux: macOS-раннеры пока на bash 3.2 и прощают
  # его, но образы обновляются — чиним превентивно.
  local arch="$1" expected="$2" app resources
  local dmg="$DIR/$PREFIX-desktop-$VERSION-macos-$arch.dmg"
  need hdiutil; need file
  MOUNT="$WORK/mnt"; mkdir -p "$MOUNT"
  hdiutil attach -nobrowse -readonly -mountpoint "$MOUNT" "$dmg" >/dev/null
  app="$(find "$MOUNT" -type d -name "$BUNDLE" -print -quit)"
  [[ -n "$app" ]] || fail "в $dmg нет $BUNDLE"
  resources="$app/Contents/app/resources"
  assert_cores "$resources" "" "$expected"
  # 0.8.6: сборок Slipstream для macOS нет — клиента в пакете быть не должно.
  [[ ! -e "$resources/slipstream-client" ]] || fail "в macOS-пакете оказался slipstream-client (для macOS его не собирают)"
  "$resources/trusttunnel" --version | grep -qi trusttunnel || fail "macOS TrustTunnel не запускается"
  hdiutil detach "$MOUNT" >/dev/null; MOUNT=""
  echo "macOS $arch DMG: все ядра и TrustTunnel — OK"
}

check_classic() {
  need tar; need file
  local target ext root expected suffix
  for target in windows-x86 windows-x64 linux-x86 linux-armv7; do
    case "$target" in
      windows-x86) ext=zip; suffix=.exe; expected='PE32 executable.*Intel 80386' ;;
      windows-x64) ext=zip; suffix=.exe; expected='PE32\+ executable.*x86-64' ;;
      linux-x86) ext=tar.gz; suffix=""; expected='ELF 32-bit.*Intel 80386' ;;
      linux-armv7) ext=tar.gz; suffix=""; expected='ELF 32-bit.*ARM' ;;
    esac
    local archive="$DIR/$PREFIX-desktop-$VERSION-$target-classic.$ext"
    root="$WORK/$target"; mkdir -p "$root"
    if [[ "$ext" == zip ]]; then extract_zip "$archive" "$root"; else tar -xzf "$archive" -C "$root"; fi
    assert_classic_cores "$root/$APP/resources" "$suffix" "$expected"
  done
  # 0.8.7-b: в Classic Lite не должно быть кода «Моих серверов» (:proservers) и русского хардкода интерфейса.
  if [[ "$PREFIX" == HydraLite ]]; then
    local jar="$DIR/$PREFIX-desktop-$VERSION-classic.jar"
    if [[ ! -f "$jar" ]]; then
      # В CI classicDist кладёт JAR в desktop/build/libs/, а dist/ содержит только архивы.
      jar="$HYDRA_ROOT/desktop/build/libs/hydra-classic.jar"
    fi
    [[ -f "$jar" ]] || fail "в релизе нет Classic Lite JAR ($jar)"
    local tmp="$WORK/classic-lite"; mkdir -p "$tmp"
    extract_zip "$jar" "$tmp"
    local cls
    cls="$(find "$tmp" -type f -name '*.class' -print)"
    # Компиляционная заглушка MyServer (пустой data-класс для Store) допустима;
    # реальные классы панелей/клиентов :proservers в Classic Lite недопустимы.
    if grep -E 'ru/gidravpn/hydra/proservers/' <<<"$cls" | grep -qvE 'ru/gidravpn/hydra/proservers/(MyServer\$Companion|MyServer)\.class'; then
      fail "в Classic Lite JAR оказались классы :proservers"
    fi
    # UiLang.RU / ссылки на клиентов панелей в Classic Lite недопустимы: интерфейс берётся из локализаций.
    find "$tmp" -type f -name '*.class' -print0 | xargs -0 -r strings | \
      grep -qE 'UiLang\.RU|/opt/remnawave|/opt/hiddify-manager|/panel/api/clients/add' && \
      fail "в Classic Lite JAR найдены русский хардкод или ссылки на панели :proservers"
  fi
  echo "Classic Windows x86/x64 и Linux x86/armv7: все ядра и TrustTunnel — OK"
}

check_ios() {
  local edition="$1" prefix group expected_display expected_name
  if [[ "$edition" == lite ]]; then
    prefix="HydraLite"
    group="group.ru.gidravpn.hydralite"
    expected_display="Hydra"
    expected_name="Hydra Lite"
  else
    prefix="Hydra"
    group="group.ru.gidravpn.hydra"
    expected_display="Hydra"
    expected_name="Hydra"
  fi
  local ipa="$DIR/$prefix-ios-$VERSION-unsigned.ipa" tunnel appex framework dependency info
  need file; need nm; need otool; need strings
  mkdir -p "$WORK/ipa"
  extract_zip "$ipa" "$WORK/ipa"
  appex="$WORK/ipa/Payload/$expected_display.app/PlugIns/HydraTunnel.appex"
  tunnel="$appex/HydraTunnel"
  [[ -f "$tunnel" ]] || fail "в IPA нет $expected_display.app/PlugIns/HydraTunnel.appex/HydraTunnel"
  assert_arch "$tunnel" 'Mach-O 64-bit executable arm64'
  if find "$WORK/ipa/Payload" -type f -name trusttunnel_client -print -quit | grep -q .; then
    fail "iOS содержит subprocess trusttunnel_client вместо in-process framework"
  fi
  framework="$appex/Frameworks/VpnClientFramework.framework/VpnClientFramework"
  [[ -f "$framework" ]] || fail "dynamic VpnClientFramework отсутствует в Frameworks HydraTunnel.appex"
  assert_arch "$framework" 'Mach-O 64-bit dynamically linked shared library arm64'
  otool -L "$tunnel" | awk '{print $1}' | grep -Fxq '@rpath/VpnClientFramework.framework/VpnClientFramework' \
    || fail "HydraTunnel не линкует exact @rpath/VpnClientFramework"
  # grep -q closes the pipe on the first match; nm/strings/otool with large
  # output then die on SIGPIPE and under set -o pipefail a PASSING check fails
  # (iOS CI 0.8.5-b run 46320309109 - the same race c2b6c0e fixed in
  # build-trusttunnel-ios.sh). grep without -q drains the pipe; the exit code
  # is identical.
  otool -l "$tunnel" | grep -A2 'cmd LC_RPATH' | grep '@executable_path/Frameworks' >/dev/null \
    || fail "в HydraTunnel нет LC_RPATH @executable_path/Frameworks"
  otool -D "$framework" | grep '^@rpath/VpnClientFramework.framework/VpnClientFramework$' >/dev/null \
    || fail "VpnClientFramework имеет неправильный install name"
  nm -gU "$framework" | grep '_OBJC_CLASS_\$_VpnClient' >/dev/null \
    || fail "VpnClientFramework не экспортирует Objective-C class VpnClient"
  strings "$framework" | grep 'startSocks' >/dev/null || fail "VpnClientFramework не содержит SOCKS-адаптер startSocks"
  # Все сторонние зависимости должны быть статически внутри framework; внешний неизвестный dylib недопустим.
  while IFS= read -r dependency; do
    case "$dependency" in
      /usr/lib/*|/System/Library/*|@rpath/VpnClientFramework.framework/VpnClientFramework) ;;
      *) fail "неожиданная transitive dependency VpnClientFramework: $dependency" ;;
    esac
  done < <(otool -L "$framework" | tail -n +2 | awk '{print $1}')
  # Издание: bundle id, App Group, BGTask и ключи локализаций (0.8.7-b).
  info="$WORK/ipa/Payload/$expected_display.app/Info.plist"
  [[ -f "$info" ]] || fail "в IPA нет $expected_display.app/Info.plist"
  local want_bundle="ru.gidravpn.hydra"
  [[ "$edition" == lite ]] && want_bundle="ru.gidravpn.hydralite"
  [[ "$(/usr/libexec/PlistBuddy -c 'Print :CFBundleIdentifier' "$info")" == "$want_bundle" ]] \
    || fail "CFBundleIdentifier != $want_bundle"
  [[ "$(/usr/libexec/PlistBuddy -c 'Print :HYDRA_APP_GROUP' "$info")" == "$group" ]] \
    || fail "HYDRA_APP_GROUP != $group"
  [[ "$(/usr/libexec/PlistBuddy -c 'Print :CFBundleDisplayName' "$info")" == "$expected_name" ]] \
    || fail "CFBundleDisplayName != $expected_name"
  [[ "$(/usr/libexec/PlistBuddy -c 'Print :BGTaskSchedulerPermittedIdentifiers:0' "$info")" == "$want_bundle.subscriptions" ]] \
    || fail "BGTaskSchedulerPermittedIdentifiers != $want_bundle.subscriptions"
  local want_scheme="hydra"
  if [[ "$edition" == lite ]]; then
    want_scheme="hydralite"
    [[ "$(/usr/libexec/PlistBuddy -c 'Print :HYDRA_LITE' "$info")" == "true" ]] || fail "в Lite Info.plist нет HYDRA_LITE=true"
    # Про-ключи локализаций не должны попадать в iOS-ресурсы ни в одном из 5 каталогов.
    for loc in "$WORK/ipa/Payload/$expected_display.app/"*.lproj/Localizable.strings; do
      [[ -f "$loc" ]] || continue
      if grep -qE '^"(ms_|agt_)' "$loc"; then
        fail "в Lite IPA оказались ключи локализаций ms_*/agt_* ($loc)"
      fi
    done
  fi
  # Собственная схема издания не пересекается с другим изданием (оба IPA могут стоять рядом).
  if ! /usr/libexec/PlistBuddy -c 'Print :CFBundleURLTypes:0:CFBundleURLSchemes' "$info" | grep -Fxq "$want_scheme"; then
    fail "в Info.plist нет схемы издания $want_scheme"
  fi
  local other_scheme="hydralite"
  [[ "$edition" == lite ]] && other_scheme="hydra"
  if /usr/libexec/PlistBuddy -c 'Print :CFBundleURLTypes:0:CFBundleURLSchemes' "$info" | grep -Fxq "$other_scheme"; then
    fail "в $edition Info.plist есть чужая схема $other_scheme"
  fi
  echo "iOS $edition IPA: arm64 Network Extension, dynamic TrustTunnel, install name/runpath/dependencies, bundle id/App Group — OK"
}

case "$KIND" in
  windows-x64) check_windows ;;
  linux-x64) check_linux x64 'ELF 64-bit.*x86-64' ;;
  linux-arm64) check_linux arm64 'ELF 64-bit.*aarch64|ELF 64-bit.*ARM aarch64' ;;
  macos-arm64) check_macos arm64 'arm64' ;;
  macos-x64) check_macos x64 'x86_64' ;;
  classic) check_classic ;;
  ios) check_ios pro ;;
  ios-lite) check_ios lite ;;
  *) fail "неизвестная цель $KIND" ;;
esac
