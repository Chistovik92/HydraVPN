#!/usr/bin/env bash
#
# Ядро sing-box для Android (0.8.6): libbox.aar из исходников форка hiddify/hiddify-sing-box (ветка v5),
# закреплённого коммитом в desktop/build.gradle.kts (val hiddifyCommit), → app/libs/libbox.aar.
# Так же собирает CI (.github/workflows/android.yml). iOS — ios/Bridge/build.sh.
#
# У форка тот же путь модуля github.com/sagernet/sing-box, поэтому он заменяет исходный sing-box один к одному;
# база — 1.15.0-alpha.16, сверх того — протоколы и транспорты Hiddify (см. docs/versions/0.8.6.md).
# Правка REALITY (SagerNet/sing-box#4520) с 1.14.5 в апстриме — не нужна.
#
# Рядом кладутся app/libs/libbox.aar.version (строка версии, вшитая в ядро) и libbox.aar.patch (метка для
# release.sh: UPSTREAM-FIXED — патч не накладывается).
#
# Нужны: Go 1.27, Android NDK, git. 15 подмодулей форка (replace/…) скачиваются сами.
# Использование:  scripts/build-libbox.sh [каталог-для-исходников]
#
set -euo pipefail
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SING_BOX_VERSION="$(sed -n 's/^val singBoxVersion = "\([^"]*\)".*/\1/p' "$REPO/desktop/build.gradle.kts" | head -1)"
HIDDIFY_COMMIT="$(sed -n 's/^val hiddifyCommit = "\([^"]*\)".*/\1/p' "$REPO/desktop/build.gradle.kts" | head -1)"
[[ -n "$SING_BOX_VERSION" && -n "$HIDDIFY_COMMIT" ]] || { echo "ОШИБКА: нет singBoxVersion/hiddifyCommit в desktop/build.gradle.kts" >&2; exit 1; }
WORK="${1:-$(mktemp -d)}/sing-box"

NDK="${ANDROID_NDK_HOME:-}"
if [[ -z "$NDK" ]]; then
  SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/AppData/Local/Android/Sdk}}"
  NDK="$(ls -d "$SDK"/ndk/* 2>/dev/null | sort -V | tail -1)"
fi
[[ -d "$NDK" ]] || { echo "ОШИБКА: не найден Android NDK (задайте ANDROID_NDK_HOME)" >&2; exit 1; }
export ANDROID_NDK_HOME="$NDK"

rm -rf "$WORK"
# Полная история ветки v5: закреплённый коммит может отставать от вершины, а
# `git fetch origin <короткий-SHA>` отклоняется сервером («couldn't find remote ref»).
git -c advice.detachedHead=false clone -q --branch v5 https://github.com/hiddify/hiddify-sing-box "$WORK"
if [[ "$(git -C "$WORK" rev-parse HEAD)" != "$HIDDIFY_COMMIT" ]]; then
  git -C "$WORK" -c advice.detachedHead=false checkout -q "$HIDDIFY_COMMIT"
fi
[[ "$(git -C "$WORK" rev-parse HEAD)" == "$HIDDIFY_COMMIT" ]] || { echo "ОШИБКА: не получен коммит $HIDDIFY_COMMIT" >&2; exit 1; }
git -C "$WORK" submodule update -q --init --depth 1
# Версия вшивается коротким хешем — по ней release.sh проверяет, что в AAR ядро нужного коммита.
SHORT="${HIDDIFY_COMMIT:0:7}"
[[ "$SING_BOX_VERSION" == "hiddify-$SHORT" ]] || {
    echo "ОШИБКА: singBoxVersion '$SING_BOX_VERSION' не соответствует hiddify-$SHORT (коммит $HIDDIFY_COMMIT)" >&2; exit 1; }
echo "==> hiddify-sing-box $SHORT (hiddify/hiddify-sing-box, ветка v5), $(go version)"

# gomobile закреплён в go.mod форка (v0.1.12).
cd "$WORK"
GOBIN="$(mktemp -d)"
export GOBIN
go install github.com/sagernet/gomobile/cmd/gomobile github.com/sagernet/gomobile/cmd/gobind
export PATH="$GOBIN:$PATH"
gomobile init
# with_gvisor — туннель (stack gvisor), with_quic/with_utls/with_wireguard/with_clash_api — как раньше;
# with_awg, with_masque, with_kcp, with_sudoku, with_bond, with_call, with_xdrive — протоколы и группы Hiddify;
# with_naive_outbound — исходящий Naive (0.8.6).
# -checklinkname=0 и теги badlinkname,tfogo_checklinkname0 обязательны: иначе «invalid reference to os.checkPidfdOnce».
TAGS="with_quic,with_wireguard,with_utls,with_clash_api,with_gvisor,with_awg,with_masque,with_kcp,with_sudoku,with_bond,with_call,with_xdrive,with_naive_outbound,badlinkname,tfogo_checklinkname0"
export GOFLAGS=-mod=mod
gomobile bind -v -androidapi 24 -javapkg=io.nekohasekai -libname=box \
  -tags "$TAGS" -trimpath -buildvcs=false \
  -ldflags="-X github.com/sagernet/sing-box/constant.Version=$SING_BOX_VERSION -s -w -checklinkname=0" \
  -o "$REPO/app/libs/libbox.aar" ./experimental/libbox
printf '%s\n' "$SING_BOX_VERSION" > "$REPO/app/libs/libbox.aar.version"
# Маркер для release.sh: REALITY-патч не накладывается (фикс в апстриме с 1.14.5, в форке он тоже есть).
printf 'UPSTREAM-FIXED\n' > "$REPO/app/libs/libbox.aar.patch"
echo "==> app/libs/libbox.aar (hiddify-sing-box $SING_BOX_VERSION, коммит $HIDDIFY_COMMIT)"
