#!/usr/bin/env bash
# Добавляет системный .desktop и значок в готовый DEB/RPM и убирает зависимость от xdg-utils.
# Использование: scripts/add-linux-shortcut.sh <package.deb|package.rpm> [pro|lite]
set -euo pipefail
cd "$(dirname "$0")/.."
PACKAGE="$(realpath "$1")"
EDITION="${2:-pro}"
case "$EDITION" in
  pro)  PKG="hydra-vpn";       LAUNCHER="Hydra";       DISPLAY="Hydra" ;;
  lite) PKG="hydra-vpn-lite";  LAUNCHER="HydraLite";   DISPLAY="Hydra Lite" ;;
  *) echo "Неизвестное издание: $EDITION (ожидается pro или lite)" >&2; exit 2 ;;
esac
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
DESKTOP="$WORK/$PKG.desktop"
ICON="$WORK/$PKG.png"
cp "desktop/packaging/linux/$PKG.desktop" "$DESKTOP"
cp desktop/build/icons/hydra.png "$ICON"

case "$PACKAGE" in
  *.deb)
    ROOT="$WORK/root"; CONTROL="$WORK/control"
    mkdir -p "$ROOT/usr/share/applications" "$ROOT/usr/share/icons/hicolor/512x512/apps" "$CONTROL"
    dpkg-deb -x "$PACKAGE" "$ROOT"
    dpkg-deb -e "$PACKAGE" "$CONTROL"
    # jpackage кладёт в payload свой .desktop и значок (/opt/$PKG/lib/$PKG-$LAUNCHER.desktop,
    # /opt/$PKG/lib/$LAUNCHER.png). До 0.8.3-b их ставили в меню второй иконкой; убираем из payload.
    rm -f "$ROOT/opt/$PKG/lib/$PKG-$LAUNCHER.desktop" "$ROOT/opt/$PKG/lib/$LAUNCHER.png"
    install -m 644 "$DESKTOP" "$ROOT/usr/share/applications/$PKG.desktop"
    # 0.8.6-a2: second entry - the uninstaller (same snap animation, then package removal).
    install -m 644 "desktop/packaging/linux/$PKG-uninstall.desktop" "$ROOT/usr/share/applications/$PKG-uninstall.desktop"
    install -m 644 "$ICON" "$ROOT/usr/share/icons/hicolor/512x512/apps/$PKG.png"
    sed -i -E 's/(^Depends:.*), xdg-utils/\1/; s/^Depends: xdg-utils, /Depends: /; /^Depends: xdg-utils$/d' "$CONTROL/control"
    sed -i '/^Installed-Size:/d' "$CONTROL/control"
    # В DEBIAN не должно быть пустых строк: dpkg воспринимает текст после них как второй control.
    sed -i '/^$/d' "$CONTROL/control"
    printf 'Installed-Size: %s\n' "$(du -sk "$ROOT" | cut -f1)" >> "$CONTROL/control"
    # 0.8.3-rc1: postinst чистит второй ярлык, оставшийся после обновления с 0.8.3-a и ранее.
    rm -f "$CONTROL/prerm"
    cat > "$CONTROL/postinst" <<EOF
#!/bin/sh
# Убрать ярлык, оставшийся от jpackage-пакетов 0.8.3-a и ранее (вторая иконка в меню).
set -e
case "\$1" in
  configure)
    rm -f /usr/share/applications/$PKG-$LAUNCHER.desktop \\
          /usr/local/share/applications/$PKG-$LAUNCHER.desktop
    if command -v update-desktop-database >/dev/null 2>&1; then
      update-desktop-database -q 2>/dev/null || true
    fi
    ;;
esac
exit 0
EOF
    chmod 0755 "$CONTROL/postinst"
    mv "$CONTROL" "$ROOT/DEBIAN"
    dpkg-deb --root-owner-group --build "$ROOT" "$PACKAGE" >/dev/null
    ;;
  *.rpm)
    ROOT="$WORK/root"
    mkdir -p "$ROOT"
    (cd "$ROOT" && rpm2cpio "$PACKAGE" | cpio -idm --quiet)
    # jpackage кладёт в payload свой .desktop и значок; до 0.8.3-b их ставили в меню второй иконкой — убираем.
    rm -f "$ROOT/opt/$PKG/lib/$PKG-$LAUNCHER.desktop" "$ROOT/opt/$PKG/lib/$LAUNCHER.png"
    install -d -m 755 "$ROOT/usr/share/applications" "$ROOT/usr/share/icons/hicolor/512x512/apps"
    install -m 644 "$DESKTOP" "$ROOT/usr/share/applications/$PKG.desktop"
    # 0.8.6-a2: second entry - the uninstaller (same snap animation, then package removal).
    install -m 644 "desktop/packaging/linux/$PKG-uninstall.desktop" "$ROOT/usr/share/applications/$PKG-uninstall.desktop"
    install -m 644 "$ICON" "$ROOT/usr/share/icons/hicolor/512x512/apps/$PKG.png"
    VERSION="$(rpm -qp --qf '%{VERSION}' "$PACKAGE")"
    RELEASE="$(rpm -qp --qf '%{RELEASE}' "$PACKAGE")"
    ARCH="$(rpm -qp --qf '%{ARCH}' "$PACKAGE")"
    export HYDRA_RPM_ROOT="$ROOT" HYDRA_RPM_VERSION="$VERSION" HYDRA_RPM_RELEASE="$RELEASE" HYDRA_RPM_ARCH="$ARCH" HYDRA_RPM_PKG="$PKG" HYDRA_RPM_LAUNCHER="$LAUNCHER" HYDRA_RPM_DISPLAY="$DISPLAY"
    cat > "$WORK/$PKG.spec" <<'EOF'
Name: %{getenv:HYDRA_RPM_PKG}
Version: %{getenv:HYDRA_RPM_VERSION}
Release: %{getenv:HYDRA_RPM_RELEASE}
Summary: %{getenv:HYDRA_RPM_DISPLAY}
License: GPL-3.0-or-later
Group: Network
Vendor: Hydra VPN
AutoReqProv: no
BuildArch: %{getenv:HYDRA_RPM_ARCH}
%description
%{getenv:HYDRA_RPM_DISPLAY} VPN client
%install
cp -a %{getenv:HYDRA_RPM_ROOT}/. %{buildroot}/
# 0.8.3-rc1: чистим второй ярлык, оставшийся после обновления с 0.8.3-a и ранее.
# Lua-скриптлет вместо shell-%post: shell-скриптлет даёт авто-Requires: /bin/sh,
# который ломает rpm -Uvh на системах без базы зависимостей (Ubuntu CI). Луа не даёт /bin/sh.
%post -p <lua>
os.remove("/usr/share/applications/%{getenv:HYDRA_RPM_PKG}-%{getenv:HYDRA_RPM_LAUNCHER}.desktop")
os.remove("/usr/local/share/applications/%{getenv:HYDRA_RPM_PKG}-%{getenv:HYDRA_RPM_LAUNCHER}.desktop")
os.execute("update-desktop-database -q >/dev/null 2>&1 || true")
%files
/opt
/usr/share/applications
/usr/share/icons/hicolor
/usr/share/licenses
EOF
    rpmbuild --quiet --define "_topdir $WORK/rpmbuild" --define "_binary_payload w9.gzdio" --define "_build_id_links none" -bb "$WORK/$PKG.spec"
    cp "$WORK/rpmbuild/RPMS/$ARCH"/*.rpm "$PACKAGE"
    ;;
  *) echo "Ожидается DEB или RPM: $PACKAGE" >&2; exit 2 ;;
esac
