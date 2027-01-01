#!/usr/bin/env bash
#
# Пакеты Hydra Desktop для ТЕКУЩЕЙ ОС (jpackage умеет собирать только под свою
# платформу, поэтому в CI это матрица раннеров, см. .github/workflows/desktop.yml).
#
#   HYDRA_EDITION=pro|lite scripts/package-desktop.sh <windows-x64|linux-x64|linux-arm64|macos-arm64|macos-x64> [gradle]
#   (или вторым/третьим аргументом: scripts/package-desktop.sh <target> [gradle] [pro|lite])
#
# Результат — в dist/:
#   Pro:  Hydra-desktop-<v>-...
#   Lite: HydraLite-desktop-<v>-...
# Каждый пакет содержит ядра sing-box и Xray своей платформы; перед выкладкой проверяется,
# что ядро внутри и что собранное приложение запускается (дымовой тест).
#
set -euo pipefail
cd "$(dirname "$0")/.."

TARGET="$1"
GRADLE="${2:-gradle}"
step() { printf '\n==> %s\n' "$*"; }
err() { echo "::error::$*" >&2; exit 1; }
EDITION="${3:-${HYDRA_EDITION:-pro}}"
case "$EDITION" in
  pro)  PREFIX="Hydra";     APP="Hydra";      LAUNCHER_NAME="Hydra";      PKG="hydra-vpn";      URL_SCHEME="hydra";      VENDOR="Hydra VPN" ;;
  lite) PREFIX="HydraLite"; APP="Hydra Lite"; LAUNCHER_NAME="HydraLite"; PKG="hydra-vpn-lite"; URL_SCHEME="hydralite"; VENDOR="Hydra VPN" ;;
  *) err "неизвестное издание $EDITION (ожидается pro или lite)" ;;
esac
VERSION="$(sed -n 's/.*versionName *= *"\([^"]*\)".*/\1/p' app/build.gradle.kts | head -1)"
BIN="desktop/build/compose/binaries/main"
DIST="dist"
NAME="$PREFIX-desktop-$VERSION-$TARGET"
GRADLE_OPTION="-PhydraEdition=$EDITION"
export HYDRA_EDITION="$EDITION"
rm -rf "$DIST"; mkdir -p "$DIST"

# Кодирует пре-релиз в третье число версии пакета — как winPkgVersion в desktop/build.gradle.kts:
# 0.8.2 → 0.8.299, 0.8.3-a → 0.8.310, 0.8.3-rc1 → 0.8.361. Раньше jpackage получал "${VERSION%%-*}"
# (голый 0.8.2 на всех пре-релизах), и apt/rpm считали обновление «не новее» — приложение пропадало (Simply Linux).
pkg_version() {
  local v="$1" core suffix major minor patch n stage
  core="${v%%-*}"; suffix="${v#*-}"; [ "$suffix" = "$v" ] && suffix=""
  major="${core%%.*}"; minor="${core#*.}"; patch="${minor#*.}"; minor="${minor%%.*}"; patch="${patch%%.*}"
  : "${minor:=0}"; : "${patch:=0}"
  n="$(printf '%s' "$suffix" | tr -cd '0-9')"; n="${n:-1}"
  case "$suffix" in
    "")        stage=99 ;;
    rc*|RC*)   stage=$((60 + n)) ;;
    b*|B*)     stage=$((30 + n - 1)) ;;
    a*|A*)     stage=$((10 + n - 1)) ;;
    *)         stage=0 ;;   # неизвестный суффикс — как голый номер
  esac
  printf '%s.%s.%s' "$major" "$minor" "$((patch * 100 + stage))"
}

case "$TARGET" in
  windows-*) CORE="sing-box.exe"; XRAY="xray.exe"; OPENFLUX="openflux.exe"; OLCRTC="olcrtc.exe"; BYEDPI="ciadpi.exe"; SPOOFDPI="spoofdpi.exe"; TRUSTTUNNEL="trusttunnel.exe"; WDTT="wdtt.exe"; APP_DIR="$BIN/app/$LAUNCHER_NAME"; LAUNCHER="$APP_DIR/$LAUNCHER_NAME.exe"; RES="$APP_DIR/app/resources" ;;
  linux-*)   CORE="sing-box";     XRAY="xray"; OPENFLUX="openflux"; OLCRTC="olcrtc"; BYEDPI="ciadpi"; SPOOFDPI="spoofdpi"; TRUSTTUNNEL="trusttunnel"; WDTT="wdtt"; APP_DIR="$BIN/app/$LAUNCHER_NAME"; LAUNCHER="$APP_DIR/bin/$LAUNCHER_NAME";  RES="$APP_DIR/lib/app/resources" ;;
  macos-*)   CORE="sing-box";     XRAY="xray"; OPENFLUX="openflux"; OLCRTC="olcrtc"; BYEDPI="ciadpi"; SPOOFDPI="spoofdpi"; TRUSTTUNNEL="trusttunnel"; WDTT="wdtt"; APP_DIR="$BIN/app/$LAUNCHER_NAME.app"; LAUNCHER="$APP_DIR/Contents/MacOS/$LAUNCHER_NAME"; RES="$APP_DIR/Contents/app/resources" ;;
  *) err "неизвестная цель $TARGET" ;;
esac

step "Сборка ($TARGET, издание $EDITION, версия $VERSION)"
case "$TARGET" in
  windows-*) "$GRADLE" "$GRADLE_OPTION" :desktop:createDistributable :desktop:packageMsi :desktop:packageExe --stacktrace ;;
  linux-*)
    # DEB/RPM — jpackage из ГОТОВОГО образа (--app-image): packageDeb/packageRpm Compose
    # пересобирают образ сами и теряют бит исполнения у ядра.
    "$GRADLE" "$GRADLE_OPTION" :desktop:createDistributable --stacktrace
    JPACKAGE="${JAVA_HOME:+$JAVA_HOME/bin/}jpackage"
    for type in deb rpm; do
      mkdir -p "$BIN/$type"
      "$JPACKAGE" --type "$type" --app-image "$APP_DIR" --dest "$BIN/$type" \
        --name "$LAUNCHER_NAME" --app-version "$(pkg_version "$VERSION")" --vendor "$VENDOR" \
        --description "$APP VPN client" --license-file LICENSE \
        --icon desktop/build/icons/hydra.png \
        --linux-package-name "$PKG" --linux-deb-maintainer "dev@shadowlink.local" \
        --linux-menu-group Network --linux-app-category Network \
        --linux-rpm-license-type "GPL-3.0-or-later"
    done
    # 0.8.3-b: системный ярлык — обычный файл пакета, а не результат xdg-desktop-menu из postinst/%post.
    for package in "$BIN"/deb/*.deb "$BIN"/rpm/*.rpm; do
      bash scripts/add-linux-shortcut.sh "$package" "$EDITION"
    done
    ;;
  macos-*)   "$GRADLE" "$GRADLE_OPTION" :desktop:createDistributable --stacktrace ;;
esac

step "Проверка: ядра и geo-базы внутри пакета"
[[ -f "$RES/$CORE" ]] || err "в пакете нет ядра: $RES/$CORE"
[[ -f "$RES/$XRAY" ]] || err "в пакете нет ядра Xray: $RES/$XRAY"
# 0.7.4: клиенты olcRTC (собран из закреплённого коммита, нужен Go) и OpenFlux (бинарь из релиза апстрима).
[[ -f "$RES/$OPENFLUX" ]] || err "в пакете нет клиента OpenFlux: $RES/$OPENFLUX"
[[ -f "$RES/$OLCRTC" ]] || err "в пакете нет клиента olcRTC: $RES/$OLCRTC (на сборочной машине нужен go)"
[[ -f "$RES/$BYEDPI" ]] || err "в пакете нет клиента ByeDPI: $RES/$BYEDPI"
# 0.8.6: SpoofDPI — второй движок обхода DPI (собран из закреплённого коммита, нужен только go).
[[ -f "$RES/$SPOOFDPI" ]] || err "в пакете нет движка SpoofDPI: $RES/$SPOOFDPI (на сборочной машине нужен go)"
# 0.8.6: WDTT — клиент WireGuard-over-TURN (собран из закреплённого коммита с патчем Hydra, нужен go).
[[ -f "$RES/$WDTT" ]] || err "в пакете нет клиента WDTT: $RES/$WDTT (на сборочной машине нужен go)"
[[ -f "$RES/$TRUSTTUNNEL" ]] || err "в пакете нет обязательного клиента TrustTunnel: $RES/$TRUSTTUNNEL"
[[ -f "$RES/LICENSE-trusttunnel" ]] || err "в пакете нет LICENSE-trusttunnel"
# 0.8.6: GPL-3.0 для клиента WDTT (отдельный исполняемый файл с патчем Hydra).
[[ -f "$RES/LICENSE-wdtt" ]] || err "в пакете нет LICENSE-wdtt"
# 0.8.6: Slipstream — готовый бинарь апстрима, входит только в пакеты для Linux x64/arm64 (Apache-2.0, LICENSE-slipstream).
case "$TARGET" in
  linux-x64|linux-arm64)
    [[ -f "$RES/slipstream-client" ]] || err "в пакете нет клиента Slipstream: $RES/slipstream-client"
    ;;
esac
if [[ -f "$RES/slipstream-client" ]]; then
  [[ -x "$RES/slipstream-client" ]] || err "клиент Slipstream в пакете не исполняемый: $RES/slipstream-client"
  [[ -f "$RES/LICENSE-slipstream" ]] || err "в пакете нет LICENSE-slipstream"
fi
[[ -d "$RES/geo/geoip" ]] || err "в пакете нет geo-баз: $RES/geo/geoip"
# 0.8.6: zapret2 (winws2 + cygwin1.dll + WinDivert + lua/) и 0.8.6-b2: zapret (winws + cygwin1.dll + WinDivert + files/fake/) — только для Windows.
case "$TARGET" in
  windows-*)
    [[ -f "$RES/zapret2/winws2.exe" ]] || err "в пакете нет zapret2: $RES/zapret2/winws2.exe"
    [[ -f "$RES/zapret2/cygwin1.dll" && -f "$RES/zapret2/WinDivert.dll" ]] || err "в пакете нет cygwin1.dll / WinDivert.dll рядом с winws2.exe"
    [[ -f "$RES/zapret2/lua/zapret-lib.lua" && -f "$RES/zapret2/lua/zapret-antidpi.lua" ]] || err "в пакете нет lua/ для zapret2"
    [[ -f "$RES/zapret/winws.exe" ]] || err "в пакете нет zapret: $RES/zapret/winws.exe"
    [[ -f "$RES/zapret/cygwin1.dll" && -f "$RES/zapret/WinDivert.dll" ]] || err "в пакете нет cygwin1.dll / WinDivert.dll рядом с winws.exe"
    [[ -d "$RES/zapret/files/fake" ]] || err "в пакете нет files/fake/ для zapret"
    # Вместе с архивами идут LGPL-библиотеки WinDivert и Cygwin: тексты лицензий и предложение исходников обязательны.
    for f in LICENSE-zapret2.txt NOTICE-WinDivert-Cygwin.txt LGPL-3.0.txt GPL-3.0.txt GPL-2.0.txt; do
      [[ -f "$RES/zapret2/$f" ]] || err "в пакете нет лицензии zapret2/$f"
    done
    for f in LICENSE-zapret.txt NOTICE-WinDivert-Cygwin.txt LGPL-3.0.txt GPL-3.0.txt GPL-2.0.txt; do
      [[ -f "$RES/zapret/$f" ]] || err "в пакете нет лицензии zapret/$f"
    done
    ;;
esac
"$RES/$CORE" version | sed -n 1p
"$RES/$XRAY" version | sed -n 1p

step "Дымовой тест: приложение запускается и живёт 20 с"
smoke_log="$(mktemp)"
case "$TARGET" in
  linux-*) HOME_SMOKE="$(mktemp -d)"; HOME="$HOME_SMOKE" XDG_CONFIG_HOME="$HOME_SMOKE/.config" xvfb-run -a "$LAUNCHER" >"$smoke_log" 2>&1 & ;;
  *) "$LAUNCHER" >"$smoke_log" 2>&1 & ;;
esac
pid=$!
sleep 20
if ! kill -0 "$pid" 2>/dev/null; then
  cat "$smoke_log"; err "приложение завершилось в первые 20 секунд"
fi
case "$TARGET" in
  windows-*) taskkill //F //IM "$LAUNCHER_NAME.exe" >/dev/null 2>&1 || true ;;
  *) pkill -f "$LAUNCHER" 2>/dev/null || kill "$pid" 2>/dev/null || true ;;
esac
# Маркер самообновления от дымового запуска (0600) не должен попадать в пакеты:
# appimagetool требует «readable for all users», codesign на macOS — «unsealed contents».
rm -f "$APP_DIR/.update-started"
grep -iE 'exception|error' "$smoke_log" | head -5 || true
echo "    запуск OK"

step "Сбор пакетов в $DIST/"
case "$TARGET" in
  windows-*)
    cp "$BIN"/msi/*.msi "$DIST/$NAME.msi"
    cp "$BIN"/exe/*.exe "$DIST/$NAME.exe"
    if command -v 7z >/dev/null 2>&1; then
      (cd "$BIN/app" && 7z a -tzip -mx=7 "$OLDPWD/$DIST/$NAME-portable.zip" "$LAUNCHER_NAME" >/dev/null)
    else
      powershell -NoProfile -Command "Compress-Archive -Path '$(cygpath -w "$APP_DIR")' -DestinationPath '$(cygpath -w "$PWD/$DIST/$NAME-portable.zip")' -Force"
    fi
    ;;
  linux-*)
    cp "$BIN"/deb/*.deb "$DIST/$NAME.deb"
    cp "$BIN"/rpm/*.rpm "$DIST/$NAME.rpm"
    bash scripts/check-linux-packages.sh "$DIST/$NAME.deb" "$DIST/$NAME.rpm" "$(pkg_version "$VERSION")" "$EDITION"
    tar -C "$BIN/app" -czf "$DIST/$NAME.tar.gz" "$LAUNCHER_NAME"

    arch="x86_64"; [[ "$TARGET" == "linux-arm64" ]] && arch="aarch64"
    appdir="$(mktemp -d)/$LAUNCHER_NAME.AppDir"
    mkdir -p "$appdir"
    cp -a "$APP_DIR" "$appdir/$LAUNCHER_NAME"
    cp desktop/build/icons/hydra.png "$appdir/$PKG.png"
    cat > "$appdir/$PKG.desktop" <<EOF
[Desktop Entry]
Type=Application
Name=$APP
Name[en]=$APP
Name[ru]=$APP
Name[uk]=$APP
Name[fa]=$APP
Name[zh_CN]=$APP
Comment=$APP VPN client
Comment[en]=$APP VPN client
Comment[ru]=Клиент VPN $APP
Comment[uk]=Клієнт VPN $APP
Comment[fa]=کلاینت VPN $APP
Comment[zh_CN]=$APP VPN 客户端
Exec=$LAUNCHER_NAME
Icon=$PKG
Categories=Network;
Terminal=false
EOF
    cat > "$appdir/AppRun" <<EOF
#!/bin/sh
HERE="\$(dirname "\$(readlink -f "\$0")")"
exec "\$HERE/$LAUNCHER_NAME/bin/$LAUNCHER_NAME" "\$@"
EOF
    chmod +x "$appdir/AppRun"
    tool="$(mktemp -d)/appimagetool"
    curl -fsSL -o "$tool" "https://github.com/AppImage/appimagetool/releases/download/continuous/appimagetool-$arch.AppImage"
    chmod +x "$tool"
    ARCH="$arch" APPIMAGE_EXTRACT_AND_RUN=1 "$tool" --no-appstream "$appdir" "$DIST/$NAME.AppImage"
    ;;
  macos-*)
    # Схема $URL_SCHEME:// в Info.plist (0.8.4-rc2): клик по ссылке в чате или письме открывает приложение.
    # jpackage Info.plist не расширяется — записи добавляет PlistBuddy до подписи, иначе код подписи увидит изменённый файл.
    plist="$APP_DIR/Contents/Info.plist"
    /usr/libexec/PlistBuddy -c 'Delete :CFBundleURLTypes' "$plist" >/dev/null 2>&1 || true
    /usr/libexec/PlistBuddy -c 'Add :CFBundleURLTypes array' "$plist" >/dev/null
    if [[ "$EDITION" == lite ]]; then
      /usr/libexec/PlistBuddy -c 'Add :CFBundleURLTypes:0:CFBundleURLName string ru.gidravpn.hydralite.desktop' "$plist" >/dev/null
    else
      /usr/libexec/PlistBuddy -c 'Add :CFBundleURLTypes:0:CFBundleURLName string ru.gidravpn.hydra.desktop' "$plist" >/dev/null
    fi
    /usr/libexec/PlistBuddy -c 'Add :CFBundleURLTypes:0:CFBundleURLSchemes array' "$plist" >/dev/null
    /usr/libexec/PlistBuddy -c "Add :CFBundleURLTypes:0:CFBundleURLSchemes:0 string $URL_SCHEME" "$plist" >/dev/null
    want_bundle="ru.gidravpn.hydra.desktop"; [[ "$EDITION" == lite ]] && want_bundle="ru.gidravpn.hydralite.desktop"
    /usr/libexec/PlistBuddy -c "Add :CFBundleIdentifier string $want_bundle" "$plist" >/dev/null 2>&1 || \
      /usr/libexec/PlistBuddy -c "Set :CFBundleIdentifier $want_bundle" "$plist" >/dev/null
    plutil -extract CFBundleIdentifier raw "$plist" | grep -qx "$want_bundle" || err "CFBundleIdentifier != $want_bundle"
    plutil -extract CFBundleURLTypes.0.CFBundleURLSchemes.0 raw "$plist" | grep -qx "$URL_SCHEME" || err "схема $URL_SCHEME:// не попала в Info.plist"
    # Без Apple Developer ID: ad-hoc подпись (обязательна для arm64) + DMG.
    codesign --force --deep --sign - "$APP_DIR"
    codesign --verify --deep --strict "$APP_DIR"
    stage="$(mktemp -d)"
    cp -R "$APP_DIR" "$stage/"
    ln -s /Applications "$stage/Applications"
    hdiutil create -volname "$PREFIX $VERSION" -srcfolder "$stage" -ov -format UDZO "$DIST/$NAME.dmg"
    ;;
esac

ls -la "$DIST"
