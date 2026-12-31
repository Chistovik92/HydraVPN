#!/usr/bin/env bash
#
# Ядро sing-box для ПК (0.8.6): девять архивов из исходников форка hiddify/hiddify-sing-box
# (ветка v5, коммит — val hiddifyCommit в desktop/build.gradle.kts) → mirror/sing-box-<версия>-<архив>.
# У форка готовых релизов для ПК нет, поэтому архивы собираются здесь, сверяются с SHA-256 из
# desktop/build.gradle.kts и публикуются в релиз `deps` командой scripts/mirror-deps.sh --publish.
#
# Формат — как у релизов SagerNet/sing-box: sing-box-<версия>-<цель>/{sing-box[.exe],LICENSE};
# имена и хеши — coreArchives (Desktop: 6 целей) и classicTargets (Classic: linux-386, linux-armv7).
# Windows 7 (Classic, 32/64 бита) остаётся на исходном sing-box 1.14.7: форку нужен Go 1.27.
#
# Нужны: Go 1.27, git, tar, jar (JDK) — для zip с прямыми слэшами.
# Использование:  scripts/build-core.sh [каталог-для-исходников]
#
set -euo pipefail
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
get() { sed -n "s/^val $1 = \"\([^\"]*\)\".*/\1/p" "$REPO/desktop/build.gradle.kts" | head -1; }
SING_BOX_VERSION="$(get singBoxVersion)"
HIDDIFY_COMMIT="$(get hiddifyCommit)"
[[ -n "$SING_BOX_VERSION" && -n "$HIDDIFY_COMMIT" ]] || { echo "ОШИБКА: нет singBoxVersion/hiddifyCommit в desktop/build.gradle.kts" >&2; exit 1; }
WORK="${1:-$(mktemp -d)}/sing-box"
OUT="$REPO/mirror"
# GNU tar из Git Bash трактует "E:/..." как удалённый хост — для архивов нужен POSIX-путь.
OUT_TAR="$(cygpath -u "$OUT" 2>/dev/null || echo "$OUT")"
mkdir -p "$OUT"

rm -rf "$WORK"
# Полная история ветки v5: закреплённый коммит может отставать от вершины, а
# `git fetch origin <короткий-SHA>` отклоняется сервером («couldn't find remote ref»).
git -c advice.detachedHead=false clone -q --branch v5 https://github.com/hiddify/hiddify-sing-box "$WORK"
if [[ "$(git -C "$WORK" rev-parse HEAD)" != "$HIDDIFY_COMMIT" ]]; then
  git -C "$WORK" -c advice.detachedHead=false checkout -q "$HIDDIFY_COMMIT"
fi
[[ "$(git -C "$WORK" rev-parse HEAD)" == "$HIDDIFY_COMMIT" ]] || { echo "ОШИБКА: не получен коммит $HIDDIFY_COMMIT" >&2; exit 1; }
git -C "$WORK" submodule update -q --init --depth 1
[[ "$SING_BOX_VERSION" == "hiddify-${HIDDIFY_COMMIT:0:7}" ]] || {
    echo "ОШИБКА: singBoxVersion '$SING_BOX_VERSION' не соответствует hiddify-${HIDDIFY_COMMIT:0:7}" >&2; exit 1; }
echo "==> hiddify-sing-box ${HIDDIFY_COMMIT:0:7}, $(go version)"

# Те же теги, что в Android и iOS (без with_gvisor: на ПК туннель — системный, stack system).
# b6df084: Windows-сборки с with_naive_outbound требуют with_purego (cronet-go), а
# -checklinkname=0 нужен для linkname-патчей под Go 1.27.5.
# 9b9a3c25: Go 1.27.5 toolchain объявляет _IsProcessorFeaturePresent и в os_windows.go,
# и в cpu_windows_arm64.go, из-за чего windows/arm64 не собирается; для этой цели
# используем Go 1.27.4 (в apk-сборках Android/iOS это не затрагивает).
TAGS_BASE="with_quic,with_wireguard,with_utls,with_clash_api,with_awg,with_masque,with_kcp,with_sudoku,with_bond,with_call,with_xdrive,with_naive_outbound,badlinkname,tfogo_checklinkname0"
# Портативные сборки без CGO: cronet-go/lib/* берёт purego-реализацию.
TAGS="$TAGS_BASE,with_purego"
TAGS_WIN="$TAGS"
# cronet-go/lib/windows_* есть только для amd64/arm64, на windows/386 naive отключаем.
TAGS_WIN386="$(echo "$TAGS_BASE" | tr ',' '\n' | grep -v '^with_naive_outbound$' | paste -sd, -)"
export CGO_ENABLED=0 GOFLAGS=-mod=mod GOTOOLCHAIN=go1.27.5
LDF="-s -w -checklinkname=0 -X github.com/sagernet/sing-box/constant.Version=$SING_BOX_VERSION"
cd "$WORK"
STAGE="$(mktemp -d)"
for t in windows-amd64 windows-arm64 windows-386 linux-amd64 linux-arm64 linux-386 linux-armv7 darwin-amd64 darwin-arm64; do
  export GOTOOLCHAIN=go1.27.5
  [ "$t" = "windows-arm64" ] && export GOTOOLCHAIN=go1.27.4
  export GOOS="${t%-*}"
  case "$t" in
    linux-armv7) export GOARCH=arm GOARM=7 ;;
    windows-386|linux-386) export GOARCH=386; unset GOARM ;;
    *) export GOARCH="${t##*-}"; unset GOARM ;;
  esac
  d="$STAGE/sing-box-$SING_BOX_VERSION-$t"; mkdir -p "$d"
  tags="$TAGS"
  if [ "$GOOS" = "windows" ]; then
    if [ "$GOARCH" = "386" ]; then tags="$TAGS_WIN386"; else tags="$TAGS_WIN"; fi
  fi
  # b6df084: cmd/sing-box подставляет GOOS/GOARCH к имени бинарника в main.go;
  # собираем в фиксированное имя sing-box[.exe], иначе desktop/downloadSingBox не найдёт его в архиве.
  go build -trimpath -buildvcs=false -tags "$tags" -ldflags "$LDF" -o "$d/sing-box${GOOS/windows/.exe}" ./cmd/sing-box
  if [ "$GOOS" != "windows" ] && [ -f "$d/sing-box${GOOS}" ]; then
    mv -f "$d/sing-box${GOOS}" "$d/sing-box"
  fi
  cp LICENSE "$d/LICENSE"
  case "$GOOS" in
    windows) jar cMf "$OUT/sing-box-$SING_BOX_VERSION-$t.zip" -C "$STAGE" "sing-box-$SING_BOX_VERSION-$t" ;;
    *) tar -czf "$OUT_TAR/sing-box-$SING_BOX_VERSION-$t.tar.gz" -C "$STAGE" "sing-box-$SING_BOX_VERSION-$t" ;;
  esac
  rm -rf "$d"
  f="$(ls "$OUT"/sing-box-$SING_BOX_VERSION-$t.*)"
  echo "$t  $(sha256sum "$f" | cut -d' ' -f1)  $(basename "$f")"
done
echo "==> архивы в $OUT; сверьте SHA-256 с coreArchives и classicTargets в desktop/build.gradle.kts"
