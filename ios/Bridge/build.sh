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
# Движок обхода DPI SpoofDPI (0.8.6) — тоже частью этой сборки (пакет hydraspoof, классы Hydraspoof*): на ПК и
# Android он подпроцесс, а здесь работает внутри расширения через github.com/xvzc/spoofdpi/inprocess.
#
# Клиент WDTT (0.8.6) — так же (пакет hydrawdtt, классы Hydrawdtt*): на ПК и Android подпроцесс, здесь — пакет
# `wdtt` из клона upstream с патчем scripts/wdtt-hydra.patch (replace → third_party/wdtt/go_client).
#
# Флаги и теги — как у cmd/internal/build_libbox sing-box для `-target apple -platform ios`; плюс
# -checklinkname=0 (зависимости olcRTC и OpenFlux ссылаются на внутренности net — так собирают их апстримы).
#
# Нужны: macOS с Xcode, Go 1.27 (версия из go.mod), git. Использование: ios/Bridge/build.sh [каталог-вывода]
# BRIDGE_PREPARE_ONLY=1 — только подготовить third_party/ (клоны + патчи), без gomobile: так обновляют
# go.mod/go.sum моста (`go mod tidy` в этом каталоге), это работает на любой ОС.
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
# Полная история ветки v5: закреплённый коммит может отставать от вершины, а
# `git fetch origin <короткий-SHA>` отклоняется сервером («couldn't find remote ref»).
git -c advice.detachedHead=false clone -q --branch v5 https://github.com/hiddify/hiddify-sing-box third_party/sing-box
if [[ "$(git -C third_party/sing-box rev-parse HEAD)" != "$HIDDIFY_COMMIT" ]]; then
  git -C third_party/sing-box -c advice.detachedHead=false checkout -q "$HIDDIFY_COMMIT"
fi
[[ "$(git -C third_party/sing-box rev-parse HEAD)" == "$HIDDIFY_COMMIT" ]] || { echo "ОШИБКА: не получен коммит $HIDDIFY_COMMIT" >&2; exit 1; }
# b6df084 экспортирует поле Errno в LocalDNS{Exchange,Lookup}Result; gobind генерирует ObjC-свойство `errno`,
# которое макросится системным sys/errno.h и ломает Libbox.objc.h / Libbox_darwin.m. Swift это поле не использует.
git -C third_party/sing-box apply --whitespace=nowarn "$ROOT/scripts/ios-errno-hygiene.patch"
# b6df084 перевёл 12 методов хендлеров с *T на T; gobind (isSupported) умеет только указатели на именованные
# типы и молча пропускает такие методы, из-за чего прокси не реализуют интерфейсы. Возвращаем *T как в 8bbc71e.
git -C third_party/sing-box apply --whitespace=nowarn "$ROOT/scripts/ios-gobind-ptr.patch"
# Нужны только подмодули replace/ (go.mod: replace → third_party/sing-box/replace/…); клиенты из clients/ мост не
# использует, а на Windows их длинные пути не выкачиваются. core.longpaths — перестраховка для replace/.
git -C third_party/sing-box -c core.longpaths=true submodule update -q --init --depth 1 -- replace
echo "    sing-box: hiddify-sing-box ${HIDDIFY_COMMIT:0:7} (ветка v5)"

# SpoofDPI — тот же коммит, что у ПК и Android (spoofDpiCommit в desktop/build.gradle.kts), и тот же патч
# scripts/spoofdpi-hydra.patch: сборка без cgo и вход для запуска внутри процесса (пакет inprocess).
# Каждый раз заново: после патча дерево грязное, повторный checkout его не очищает.
SPOOF_DPI_COMMIT="${SPOOF_DPI_COMMIT:-$(get spoofDpiCommit)}"
[[ -n "$SPOOF_DPI_COMMIT" ]] || { echo "ОШИБКА: нет spoofDpiCommit в desktop/build.gradle.kts" >&2; exit 1; }
rm -rf third_party/spoofdpi
git init -q third_party/spoofdpi
git -C third_party/spoofdpi remote add origin https://github.com/xvzc/spoofdpi.git
git -C third_party/spoofdpi fetch -q --depth 1 origin "$SPOOF_DPI_COMMIT"
git -C third_party/spoofdpi -c advice.detachedHead=false checkout -q FETCH_HEAD
[[ "$(git -C third_party/spoofdpi rev-parse HEAD)" == "$SPOOF_DPI_COMMIT" ]] || { echo "ОШИБКА: не получен коммит $SPOOF_DPI_COMMIT" >&2; exit 1; }
git -C third_party/spoofdpi apply --whitespace=nowarn "$ROOT/scripts/spoofdpi-hydra.patch"
echo "    spoofdpi: ${SPOOF_DPI_COMMIT:0:7} + scripts/spoofdpi-hydra.patch"

# WDTT — тот же коммит и тот же патч, что у ПК и Android (wdttCommit в desktop/build.gradle.kts): пакет `wdtt` —
# клиент с входом для запуска внутри процесса (go.mod: replace → third_party/wdtt/go_client).
WDTT_COMMIT="${WDTT_COMMIT:-$(get wdttCommit)}"
[[ -n "$WDTT_COMMIT" ]] || { echo "ОШИБКА: нет wdttCommit в desktop/build.gradle.kts" >&2; exit 1; }
rm -rf third_party/wdtt
git init -q third_party/wdtt
git -C third_party/wdtt remote add origin https://github.com/SpaceNeuroX/proxy-turn-vk-android.git
git -C third_party/wdtt fetch -q --depth 1 origin "$WDTT_COMMIT"
git -C third_party/wdtt -c advice.detachedHead=false checkout -q FETCH_HEAD
[[ "$(git -C third_party/wdtt rev-parse HEAD)" == "$WDTT_COMMIT" ]] || { echo "ОШИБКА: не получен коммит $WDTT_COMMIT" >&2; exit 1; }
git -C third_party/wdtt apply --whitespace=nowarn "$ROOT/scripts/wdtt-hydra.patch"
echo "    wdtt: ${WDTT_COMMIT:0:7} + scripts/wdtt-hydra.patch"

# Две копии pion/webrtc на transport/v4 — in-proxy Psiphon (Psiphon-Labs/pion-webrtc) и Call tunnel
# (kulikov0/headless-client, тег `with_call`). В этом модуле pion/srtp собрана на transport/v5 (OpenFlux, WDTT),
# и без правки обе копии не компилируются (srtp.Config.BufferFactory). Версии берутся из go.mod; если апстрим перейдёт
# на transport/v5 сам, патч перестанет накладываться, и сборка остановится с ошибкой git apply.
# Коммит версии из go.mod берётся через `go mod download -json`: модуль при этом сверяется с go.sum.
pinned_commit() { # модуль → полный хеш коммита его версии из go.mod
  local ver
  ver="$(go list -m -f '{{.Version}}' "$1")"
  [[ -n "$ver" ]] || { echo "ОШИБКА: $1 нет в go.mod" >&2; exit 1; }
  go mod download -json "$1@$ver" | tr -d '\n' | sed -n 's/.*"Hash": *"\([0-9a-f]\{40\}\)".*/\1/p'
}
clone_patched() { # каталог, репозиторий, модуль из go.mod, патч
  local commit
  commit="$(pinned_commit "$3")"
  [[ -n "$commit" ]] || { echo "ОШИБКА: не получен коммит версии $3" >&2; exit 1; }
  rm -rf "third_party/$1"
  git init -q "third_party/$1"
  git -C "third_party/$1" remote add origin "$2"
  git -C "third_party/$1" fetch -q --depth 1 origin "$commit"
  git -C "third_party/$1" -c advice.detachedHead=false checkout -q FETCH_HEAD
  git -C "third_party/$1" apply --whitespace=nowarn "$ROOT/scripts/$4"
  echo "    $1: ${commit:0:7} + scripts/$4"
}
clone_patched pion-webrtc https://github.com/Psiphon-Labs/pion-webrtc.git github.com/Psiphon-Labs/pion-webrtc/v4 ios-pion-webrtc-srtp-v5.patch
clone_patched headless-client https://github.com/kulikov0/headless-client.git github.com/kulikov0/headless-client ios-headless-client-srtp-v5.patch

if [[ "${BRIDGE_PREPARE_ONLY:-0}" == "1" ]]; then echo "Исходники готовы: $PWD/third_party"; exit 0; fi

# gomobile закреплён в go.mod моста.
go install github.com/sagernet/gomobile/cmd/gomobile github.com/sagernet/gomobile/cmd/gobind
export PATH="$PATH:$(go env GOPATH)/bin"
gomobile init

# with_gvisor, with_quic, with_wireguard, with_utls, with_clash_api, with_dhcp, with_low_memory — как раньше;
# with_awg, with_masque, with_kcp, with_sudoku, with_bond, with_call, with_xdrive, with_naive_outbound — протоколы и группы Hiddify.
TAGS="with_gvisor,with_quic,with_wireguard,with_utls,with_clash_api,with_dhcp,with_low_memory,with_awg,with_masque,with_kcp,with_sudoku,with_bond,with_call,with_xdrive,with_naive_outbound,badlinkname,tfogo_checklinkname0"
export GOFLAGS=-mod=mod
gomobile bind -v -target ios -libname=box -trimpath -buildvcs=false \
  -ldflags "-X github.com/sagernet/sing-box/constant.Version=$SING_BOX_VERSION -s -w -checklinkname=0" \
  -tags "$TAGS" -o "$OUT/Libbox.xcframework" \
  github.com/sagernet/sing-box/experimental/libbox ./hydraolc ./hydraflux ./hydraspoof ./hydrawdtt
echo "Готово: $OUT/Libbox.xcframework"
