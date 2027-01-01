#!/usr/bin/env bash
# Переменные окружения для `xcodegen generate` по изданию iOS (0.8.7-b).
#   source scripts/ios-edition-env.sh pro
#   source scripts/ios-edition-env.sh lite
# Значения по умолчанию (pro) выставлены для локальной генерации без скрипта.
set -euo pipefail

edition="${1:-${HYDRA_EDITION:-pro}}"
case "$edition" in
  pro)
    export HYDRA_EDITION=pro
    export HYDRA_APP_NAME=Hydra
    export HYDRA_BUNDLE_PREFIX=ru.gidravpn
    export HYDRA_BUNDLE_ID=ru.gidravpn.hydra
    export HYDRA_APP_GROUP=group.ru.gidravpn.hydra
    export HYDRA_APP_ID_PREFIX=ru.gidravpn.hydra
    export HYDRA_APP_DISPLAY_NAME=Hydra Lite
    export HYDRA_APPICON=AppIcon
    export HYDRA_INFOPLIST_APP=Hydra/Info.plist
    export HYDRA_INFOPLIST_TUNNEL=HydraTunnel/Info.plist
    export HYDRA_INFOPLIST_AWG=HydraAWG/Info.plist
    export HYDRA_INFOPLIST_WIDGETS=HydraWidgets/Info.plist
    export HYDRA_ENTITLEMENTS_APP=Hydra/Hydra.entitlements
    export HYDRA_ENTITLEMENTS_TUNNEL=HydraTunnel/HydraTunnel.entitlements
    export HYDRA_ENTITLEMENTS_AWG=HydraAWG/HydraAWG.entitlements
    export HYDRA_ENTITLEMENTS_WIDGETS=HydraWidgets/HydraWidgets.entitlements
    ;;
  lite)
    export HYDRA_EDITION=lite
    export HYDRA_APP_NAME=HydraLite
    export HYDRA_BUNDLE_PREFIX=ru.gidravpn
    export HYDRA_BUNDLE_ID=ru.gidravpn.hydralite
    export HYDRA_APP_GROUP=group.ru.gidravpn.hydralite
    export HYDRA_APP_ID_PREFIX=ru.gidravpn.hydralite
    export HYDRA_APP_DISPLAY_NAME=Hydra
    export HYDRA_APPICON=AppIconLite
    export HYDRA_INFOPLIST_APP=Hydra/InfoLite.plist
    export HYDRA_INFOPLIST_TUNNEL=HydraTunnel/InfoLite.plist
    export HYDRA_INFOPLIST_AWG=HydraAWG/InfoLite.plist
    export HYDRA_INFOPLIST_WIDGETS=HydraWidgets/InfoLite.plist
    export HYDRA_ENTITLEMENTS_APP=Hydra/HydraLite.entitlements
    export HYDRA_ENTITLEMENTS_TUNNEL=HydraTunnel/HydraTunnelLite.entitlements
    export HYDRA_ENTITLEMENTS_AWG=HydraAWG/HydraAWGLite.entitlements
    export HYDRA_ENTITLEMENTS_WIDGETS=HydraWidgets/HydraWidgetsLite.entitlements
    ;;
  *) echo "неизвестное издание: $edition (ожидалось pro или lite)" >&2; return 1 2>/dev/null || exit 1 ;;
esac
