#!/usr/bin/env bash
#
# Сборка dnsproxy (github.com/AdguardTeam/dnsproxy, Apache-2.0) из исходников метки релиза — «Полный фильтр (dnsproxy)»,
# второй режим блокировки рекламы (0.8.7). Обычная сборка Desktop (Windows, Linux, macOS): там, где гидра собирает клиентов
# из исходников (как Slipstream, scripts/build-slipstream.sh), бинарь получается воспроизводимо из закреплённого коммита
# (задача buildDnsproxy в desktop/build.gradle.kts). Архивы Hydra Classic собирают его же кросс-сборкой через buildGoClient
# с тем же патчем. Готовые архивы релиза не берутся: патча в них нет.
#
#   scripts/build-dnsproxy.sh <каталог-результата> [рабочий-каталог] [arch]
#
# Результат: <каталог-результата>/dnsproxy(.exe). arch — amd64 (по умолчанию) или arm64. Рабочий каталог по умолчанию
# build/dnsproxy-src. Поверх метки применяется scripts/dnsproxy-hydra.patch (--filter-file, тот же, что в мобильной
# сборке). Кэш Go по умолчанию лежит в профиле пользователя — чтобы всё осталось в дереве проекта, задайте
# GOCACHE/GOMODCACHE/GOPATH и GOTMPDIR (недостающий Go Go скачивает сам; задача Gradle задаёт их внутри .gradle/hydra/go).
#
# Нужны: git и Go ≥ 1.27.4 (версия из go.mod апстрима на 98aad483). Без Go скрипт выходит с кодом 3 — сборка ПК просто
# не кладёт dnsproxy в пакет, и режим в приложении недоступен.
set -euo pipefail

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
VERSION="v0.87.2"
COMMIT="98aad48380236dec184b7c2be6284e44b4d7eae0"   # тот же, что dnsproxyCommit в desktop/build.gradle.kts
OUT="${1:?usage: build-dnsproxy.sh <output-dir> [work-dir] [arch]}"
WORK="${2:-$REPO/build/dnsproxy-src}"
ARCH="${3:-amd64}"
SRC="$WORK/src"

if ! command -v go >/dev/null 2>&1; then echo "build-dnsproxy: нет Go" >&2; exit 3; fi

# --- 1. Исходники: клон коммита, сверен, патч применён один раз -----------------------------------------------------
if [[ ! -d "$SRC/.git" ]]; then
  mkdir -p "$WORK"
  git -c core.autocrlf=false clone -q https://github.com/AdguardTeam/dnsproxy "$SRC" >/dev/null 2>&1
fi
git -C "$SRC" -c core.autocrlf=false fetch -q --depth 1 origin "$COMMIT"
git -C "$SRC" -c core.autocrlf=false checkout -q --force FETCH_HEAD
git -C "$SRC" -c core.autocrlf=false reset -q --hard HEAD
git -C "$SRC" -c core.autocrlf=false clean -fdq
HEAD_COMMIT="$(git -C "$SRC" rev-parse HEAD | tr -d '\r')"
[[ "$HEAD_COMMIT" == "$COMMIT" ]] || { echo "build-dnsproxy: $SRC не на коммите $COMMIT" >&2; exit 1; }
apply_in() { (cd "$1" && git -c core.autocrlf=false apply "${@:2}"); }   # файлы клона в LF — патчи применяются строго по байтам
if apply_in "$SRC" --check -R "$REPO/scripts/dnsproxy-hydra.patch" 2>/dev/null; then
  :
elif apply_in "$SRC" --check "$REPO/scripts/dnsproxy-hydra.patch" 2>/dev/null; then
  apply_in "$SRC" "$REPO/scripts/dnsproxy-hydra.patch"
else
  echo "build-dnsproxy: не удалось применить scripts/dnsproxy-hydra.patch" >&2; exit 1
fi

# --- 2. Сборка (чистый Go, без cgo; -buildvcs=false: дерево после apply патча «грязное») --------------------------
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
