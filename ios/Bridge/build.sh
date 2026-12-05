#!/usr/bin/env bash
#
# Libbox.xcframework для iOS (0.7.10): libbox sing-box + клиенты olcRTC и OpenFlux ОДНОЙ сборкой gomobile.
#
# Зачем одной: расширение VPN на iOS — один процесс без подпроцессов, а две gomobile-библиотеки (у каждой
# свой рантайм Go) в один бинарь не линкуются. Поэтому sing-box, olcRTC (пакет hydraolc) и OpenFlux (hydraflux)
# собираются вместе; Swift видит прежний модуль `Libbox` плюс классы Hydraolc*/Hydraflux*.
#
# Ядро (0.8.6) — форк hiddify/hiddify-sing-box (ветка v5), закреплённый коммит в desktop/build.gradle.kts
# (val hiddifyCommit). Тот же путь модуля, что у исходного sing-box, база 1.15.0-alpha.16 + протоколы Hiddify.
#
# Флаги и теги — как у cmd/internal/build_libbox sing-box для `-target apple -platform ios`; плюс
# -checklinkname=0 (зависимости olcRTC и OpenFlux ссылаются на внутренности net — так собирают их апстримы).
#
# Нужны: macOS с Xcode, Go 1.27 (версия из go.mod), git. Использование: ios/Bridge/build.sh [каталог-вывода]
#
set -euo pipefail
cd "$(dirname "$0")"
OUT="${1:-$PWD}"

ROOT="$PWD/../.."
get() { sed -n "s/^val $1 = \"\([^\"]*\)\".*/\1/p" "$ROOT/desktop/build.gradle.kts" | head -1; }
SING_BOX_VERSION="${SING_BOX_VERSION:-$(get singBoxVersion)}"
HIDDIFY_COMMIT="${HIDDIFY_COMMIT:-$(get hiddifyCommit)}"
[[ -n "$SING_BOX_VERSION" && -n "$HIDDIFY_COMMIT" ]] || { echo "ОШИБКА: нет singBoxVersion/hiddifyCommit в desktop/build.gradle.kts" >&2; exit 1; }
# Тот же коммит OpenFlux, что у ПК и Android (scripts/build-openflux.sh, desktop/build.gradle.kts).
OPENFLUX_REF="${OPENFLUX_REF:-f492a1a33b7581ad8f88118f97e0b866adda3cdc}"

# OpenFlux подключён через replace (модуль `mobile` объявлен как openflux-mobile) — нужен клон коммита.
if [[ ! -d third_party/OpenFlux/.git ]]; then
  rm -rf third_party/OpenFlux
  git init -q third_party/OpenFlux
  git -C third_party/OpenFlux remote add origin https://github.com/p1neappleXpress/OpenFlux.git
fi
git -C third_party/OpenFlux fetch -q --depth 1 origin "$OPENFLUX_REF"
git -C third_party/OpenFlux checkout -q --force FETCH_HEAD
echo "    OpenFlux: $OPENFLUX_REF"

# olcRTC заархивирован на transport/v4, а OpenFlux v0.17.1 и его SCTP уже требуют v5. Типы совместимы после замены
# импорта; локальный клон нужен из-за одного Go-рантайма и общего pion во всех трёх клиентах.
OLCRTC_REF="${OLCRTC_REF:-f3ad8fb7c0d0fa981423f83269526fa94077c23d}"
if [[ ! -d third_party/olcrtc/.git ]]; then
  rm -rf third_party/olcrtc
  git init -q third_party/olcrtc
  git -C third_party/olcrtc remote add origin https://github.com/openlibrecommunity/olcrtc.git
fi
git -C third_party/olcrtc fetch -q --depth 1 origin "$OLCRTC_REF"
git -C third_party/olcrtc checkout -q --force FETCH_HEAD
# BSD sed (macOS) требует пустой суффикс у -i, GNU sed — нет; пишем во временный файл.
find third_party/olcrtc/internal/protect -name '*.go' | while read -r f; do
  sed 's|github.com/pion/transport/v4|github.com/pion/transport/v5|g' "$f" > "$f.tmp" && mv "$f.tmp" "$f"
done
echo "    olcRTC: $OLCRTC_REF + transport/v5 compatibility"

# Ядро — клоном (go.mod: replace → third_party/sing-box); 15 подмодулей (replace/…) — вместе с ним.
rm -rf third_party/sing-box
git -c advice.detachedHead=false clone -q --depth 1 --branch v5 https://github.com/hiddify/hiddify-sing-box third_party/sing-box
# Закреплённый коммит может быть не вершиной ветки — дочитываем его отдельно.
if [[ "$(git -C third_party/sing-box rev-parse HEAD)" != "$HIDDIFY_COMMIT" ]]; then
  git -C third_party/sing-box fetch -q --depth 1 origin "$HIDDIFY_COMMIT"
  git -C third_party/sing-box -c advice.detachedHead=false checkout -q FETCH_HEAD
fi
[[ "$(git -C third_party/sing-box rev-parse HEAD)" == "$HIDDIFY_COMMIT" ]] || { echo "ОШИБКА: не получен коммит $HIDDIFY_COMMIT" >&2; exit 1; }
git -C third_party/sing-box submodule update -q --init --depth 1
echo "    sing-box: hiddify-sing-box ${HIDDIFY_COMMIT:0:7} (ветка v5)"

# gomobile закреплён в go.mod моста.
go install github.com/sagernet/gomobile/cmd/gomobile github.com/sagernet/gomobile/cmd/gobind
export PATH="$PATH:$(go env GOPATH)/bin"
gomobile init

# with_gvisor, with_quic, with_wireguard, with_utls, with_clash_api, with_dhcp, with_low_memory — как раньше;
# with_awg, with_masque, with_kcp, with_sudoku, with_bond, with_call, with_xdrive — протоколы и группы Hiddify.
TAGS="with_gvisor,with_quic,with_wireguard,with_utls,with_clash_api,with_dhcp,with_low_memory,with_awg,with_masque,with_kcp,with_sudoku,with_bond,with_call,with_xdrive,badlinkname,tfogo_checklinkname0"
export GOFLAGS=-mod=mod
gomobile bind -v -target ios -libname=box -trimpath -buildvcs=false \
  -ldflags "-X github.com/sagernet/sing-box/constant.Version=$SING_BOX_VERSION -s -w -checklinkname=0" \
  -tags "$TAGS" -o "$OUT/Libbox.xcframework" \
  github.com/sagernet/sing-box/experimental/libbox ./hydraolc ./hydraflux
echo "Готово: $OUT/Libbox.xcframework"
