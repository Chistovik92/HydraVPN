#!/usr/bin/env bash
#
# Сборка dnsproxy (github.com/AdguardTeam/dnsproxy, Apache-2.0) из исходников метки релиза — «Полный фильтр (dnsproxy)»,
# второй режим блокировки рекламы (0.8.7). Для Windows (x64 и arm64): там, где гидра собирает клиентов из исходников
# (как Slipstream, scripts/build-slipstream.sh), бинарь получается воспроизводимо из закреплённого коммита.
# Linux и macOS берут готовые архивы того же релиза (desktop/build.gradle.kts, downloadDnsproxy, SHA-256 закреплены).
#
#   scripts/build-dnsproxy.sh <каталог-результата> [рабочий-каталог] [arch]
#
# Результат: <каталог-результата>/dnsproxy(.exe). arch — amd64 (по умолчанию) или arm64. Рабочий каталог по умолчанию
# build/dnsproxy-src. Патчей нет: код апстрима не меняется. Кэш Go по умолчанию лежит в профиле пользователя —
# чтобы всё осталось в дереве проекта, задайте GOCACHE/GOMODCACHE/GOPATH (недостающий Go Go скачивает сам).
#
# Нужны: git и Go ≥ версии из go.mod апстрима. Без Go скрипт выходит с кодом 3 — сборка ПК просто не кладёт dnsproxy
# в пакет, и режим в приложении недоступен.
set -euo pipefail

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
VERSION="v0.87.1"
COMMIT="ca821e3fcaf2f419712d7e23698ed66759dddc51"   # тот же, что dnsproxyCommit в desktop/build.gradle.kts
OUT="${1:?usage: build-dnsproxy.sh <output-dir> [work-dir] [arch]}"
WORK="${2:-$REPO/build/dnsproxy-src}"
ARCH="${3:-amd64}"
SRC="$WORK/src"

if ! command -v go >/dev/null 2>&1; then echo "build-dnsproxy: нет Go" >&2; exit 3; fi

# --- 1. Исходники: клон коммита, сверен ------------------------------------------------------------------------------
if [[ ! -d "$SRC/.git" ]]; then
  mkdir -p "$WORK"
  git -c core.autocrlf=false clone -q https://github.com/AdguardTeam/dnsproxy "$SRC" >/dev/null 2>&1
fi
git -C "$SRC" -c core.autocrlf=false fetch -q --depth 1 origin "$COMMIT"
git -C "$SRC" -c core.autocrlf=false checkout -q --force FETCH_HEAD
HEAD_COMMIT="$(git -C "$SRC" rev-parse HEAD | tr -d '\r')"
[[ "$HEAD_COMMIT" == "$COMMIT" ]] || { echo "build-dnsproxy: $SRC не на коммите $COMMIT" >&2; exit 1; }

# --- 2. Сборка (чистый Go, без cgo) ------------------------------------------------------------------------------------
BUILD="$WORK/build-$ARCH"
mkdir -p "$BUILD"
( cd "$SRC" && CGO_ENABLED=0 GOOS="$(go env GOHOSTOS)" GOARCH="$ARCH" go build -trimpath -buildvcs=false -ldflags="-s -w" -o "$BUILD/dnsproxy" . )

# --- 3. Результат -----------------------------------------------------------------------------------------------------
mkdir -p "$OUT"
case "$(go env GOHOSTOS)" in
  windows) mv -f "$BUILD/dnsproxy" "$OUT/dnsproxy.exe"; BIN="$OUT/dnsproxy.exe" ;;   # go не добавляет .exe к заданному -o
  *)       mv -f "$BUILD/dnsproxy" "$OUT/dnsproxy"; BIN="$OUT/dnsproxy" ;;
esac
echo "build-dnsproxy: $BIN $(sha256sum "$BIN" | cut -d' ' -f1) $(wc -c < "$BIN") bytes"
