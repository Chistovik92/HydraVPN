#!/usr/bin/env bash
#
# Сборка SpoofDPI (github.com/xvzc/spoofdpi, Apache-2.0) — локальный SOCKS5-прокси обхода DPI, второй движок
# рядом с ByeDPI (0.8.6), — под четыре ABI (arm64-v8a, armeabi-v7a, x86_64, x86) → app/libs/spoofdpi/<abi>/libspoofdpi.so.
#
# Как libciadpi.so и libolcrtc.so, это ИСПОЛНЯЕМЫЙ файл: приложение запускает его подпроцессом из nativeLibraryDir
# (см. ByeDpiSidecar), у него свой Go-рантайм в своём процессе. Аргументы — `spoofdpi serve --app-mode socks5 …`
# без фейковых пакетов: они требуют raw-сокет, то есть права, которых у приложения нет.
#
# Нужны: Go (≥ версии из go.mod апстрима), Android NDK, git.
# Использование:  scripts/build-spoofdpi.sh [каталог-с-клоном]
#
set -euo pipefail
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

WORK="${1:-$(mktemp -d)/spoofdpi}"
NDK="${ANDROID_NDK_HOME:-}"
if [[ -z "$NDK" ]]; then
  SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/AppData/Local/Android/Sdk}}"
  NDK="$(ls -d "$SDK"/ndk/* 2>/dev/null | sort -V | tail -1)"
fi
[[ -d "$NDK" ]] || { echo "ОШИБКА: не найден Android NDK (задайте ANDROID_NDK_HOME)" >&2; exit 1; }
HOST="$(ls "$NDK/toolchains/llvm/prebuilt" | head -1)"
BIN="$NDK/toolchains/llvm/prebuilt/$HOST/bin"
EXT=""; [[ "$HOST" == windows* ]] && EXT=".cmd"

# Метка v1.7.0 (5 декабря 2026) — та же, что spoofDpiCommit в desktop/build.gradle.kts. Сменить: SPOOFDPI_REF=<sha|tag>.
SPOOFDPI_REF="${SPOOFDPI_REF:-ff973f891436de72f9c4748f95a50a6630343cc5}"
if [[ ! -d "$WORK/.git" ]]; then
  git init -q "$WORK"
  git -C "$WORK" remote add origin https://github.com/xvzc/spoofdpi.git
fi
git -C "$WORK" fetch -q --depth 1 origin "$SPOOFDPI_REF"
git -C "$WORK" checkout -q FETCH_HEAD
# Повторный запуск в тот же каталог: прошлая сборка уже применяла патч, её файлы не входят в коммит —
# возвращаем дерево к исходному, иначе `git apply` падает («already exists in working directory»).
git -C "$WORK" reset -q --hard HEAD
git -C "$WORK" clean -fdq
echo "    SpoofDPI: $SPOOFDPI_REF ($(git -C "$WORK" rev-parse --short HEAD))"
cd "$WORK"

# Патч (scripts/spoofdpi-hydra.patch) — один для всех платформ. Без cgo исходники 1.7.0 не собираются (так собирается
# desktop в desktop/build.gradle.kts: Windows, Linux, macOS): работа с сокетами написана через unix-константы, а захват
# пакетов (нужен только фейкам) под macOS и Windows ARM64 без libpcap не собирается. Для Android (cgo + NDK) тот же патч
# сборке не мешает. Ещё он добавляет вход для запуска сервера внутри процесса (iOS, ios/Bridge/build.sh): командный
# файл его не импортирует, в libspoofdpi.so эта часть не входит.
git apply --whitespace=nowarn "$REPO/scripts/spoofdpi-hydra.patch"

export CGO_ENABLED=1 GOOS=android CGO_LDFLAGS="-Wl,-z,max-page-size=16384"
build() { # abi goarch cc
  echo "==> $1"
  mkdir -p "$REPO/app/libs/spoofdpi/$1"
  GOARCH="$2" GOARM=7 CC="$BIN/$3$EXT" go build -trimpath -ldflags="-s -w" \
    -o "$REPO/app/libs/spoofdpi/$1/libspoofdpi.so" ./cmd/spoofdpi
}
build arm64-v8a   arm64 aarch64-linux-android26-clang
build armeabi-v7a arm   armv7a-linux-androideabi26-clang
build x86_64      amd64 x86_64-linux-android26-clang
build x86         386   i686-linux-android26-clang
echo "Готово: app/libs/spoofdpi/*/libspoofdpi.so"
