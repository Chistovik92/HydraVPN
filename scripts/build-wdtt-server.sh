#!/usr/bin/env bash
#
# Сервер WDTT (wdtt-server) для «Моих серверов» (0.8.6-b): статический бинарник под linux amd64 / arm64
# -> dist/wdtt-server/<arch>/wdtt-server и пакеты релиза dist/wdtt-release/Hydra-wdtt-server-<версия>-<arch>.zip (+.sha256).
#
# Источник — тот же коммит апстрима, что и у встроенного клиента (scripts/build-wdtt.sh, `wdttCommit` в
# desktop/build.gradle.kts): SpaceNeuroX/proxy-turn-vk-android, каталог server/ (GPL-3.0). У апстрима нет go.mod для
# server/ (его сборки публикуют только приложения), поэтому модуль ведёт Hydra: scripts/wdtt-server/go.mod и go.sum
# закрепляют зависимости. Сменить коммит: WDTT_REF=<sha> scripts/build-wdtt-server.sh (и пересчитать пин deploy.sh).
#
# Нужны: Go (>= 1.26), git, zip.  Использование:  scripts/build-wdtt-server.sh [amd64 arm64]
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$PWD"
OUT="$ROOT/dist/wdtt-server"
WORK="${WORK:-$(mktemp -d)}"
WDTT_REF="${WDTT_REF:-3c5ccb6ae0e80c04a81c5177e4e2d8eb0d4cc649}"
ARCHS=("$@"); [[ ${#ARCHS[@]} -gt 0 ]] || ARCHS=(amd64 arm64)

rm -rf "$WORK/upstream" "$WORK/mod"
git init -q "$WORK/upstream"
git -C "$WORK/upstream" remote add origin https://github.com/SpaceNeuroX/proxy-turn-vk-android.git
git -C "$WORK/upstream" fetch -q --depth 1 origin "$WDTT_REF"
git -C "$WORK/upstream" checkout -q FETCH_HEAD
echo "    wdtt-server: upstream@$(git -C "$WORK/upstream" rev-parse --short HEAD)"

# модуль Hydra + исходники сервера (без тестов) в подкаталоге server/
cp -r "$ROOT/scripts/wdtt-server" "$WORK/mod"
mkdir -p "$WORK/mod/server"
cp "$WORK/upstream/server/"*.go "$WORK/mod/server/"
rm -f "$WORK/mod/server/"*_test.go
if [[ ! -f "$WORK/mod/go.sum" ]]; then ( cd "$WORK/mod" && go mod tidy >/dev/null ); fi

for arch in "${ARCHS[@]}"; do
  echo "==> $arch"
  case "$arch" in
    amd64) GOARCH=amd64 ;;
    arm64) GOARCH=arm64 ;;
    *) echo "неизвестная архитектура $arch" >&2; exit 1 ;;
  esac
  d="$OUT/$arch"; mkdir -p "$d"
  ( cd "$WORK/mod" && CGO_ENABLED=0 GOOS=linux GOARCH=$GOARCH \
      go build -trimpath -ldflags "-s -w -buildid=" -o "$d/wdtt-server" ./server )
  cp "$ROOT/desktop/packaging/licenses/LICENSE-wdtt" "$d/LICENSE-wdtt"
  chmod 755 "$d/wdtt-server"
done

( cd "$OUT" && find . -type f ! -name SHA256SUMS | sort | xargs sha256sum > SHA256SUMS )
echo "Готово: $OUT"; cat "$OUT/SHA256SUMS"

# Пакеты релиза: Hydra-wdtt-server-<версия>-<arch>.zip + .sha256 (их качает установка на сервер, 0.8.6-b)
VERSION="${VERSION:-$(sed -n 's/.*versionName *= *"\([^"]*\)".*/\1/p' app/build.gradle.kts | head -1)}"
VERSION="${VERSION#v}"
REL="$ROOT/dist/wdtt-release"; rm -rf "$REL"; mkdir -p "$REL"
for arch in "${ARCHS[@]}"; do
  z="$REL/Hydra-wdtt-server-$VERSION-$arch.zip"
  ( cd "$OUT/$arch" && zip -q -X -j "$z" wdtt-server LICENSE-wdtt )
  ( cd "$REL" && sha256sum "$(basename "$z")" > "$(basename "$z").sha256" )
done
echo "Пакеты релиза: $REL"; ls -l "$REL"
