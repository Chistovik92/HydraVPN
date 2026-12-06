#!/usr/bin/env bash
#
# Сборка клиента WDTT (github.com/SpaceNeuroX/proxy-turn-vk-android, GPL-3.0) — WireGuard поверх TURN-релеев
# ВКонтакте — под ABI Android (arm64-v8a, armeabi-v7a, x86_64, x86) → app/libs/wdtt/<abi>/libwdtt.so (0.8.6).
#
# Как libopenflux.so и libspoofdpi.so, это ИСПОЛНЯЕМЫЙ файл: приложение запускает его подпроцессом из nativeLibraryDir
# (см. WdttCore) с аргументами `-mode socks -peer … -password …`: клиент сам регистрирует гостя VK Teams, создаёт звонок,
# получает TURN-креды и поднимает userspace-WireGuard + SOCKS5; tun ведёт sing-box.
#
# Сборка — из исходников метки v1.5.0 с патчем scripts/wdtt-hydra.patch (тот же патч применяет desktop/build.gradle.kts):
# из клиента удалены режимы «Ссылки VK» и «Аккаунт VK», автоматический решатель капчи и ротация браузерных профилей —
# в Hydra допустима только авторизация через VK Teams (без аккаунта VK и без капчи).
#
# Android-сборки требуют cgo (clang из NDK): без него go-линкер отказывается («requires external (cgo) linking»).
# Флаг -checklinkname=0 обязателен (зависимость github.com/wlynxg/anet ссылается на внутренности net — так же собирает сам апстрим).
#
# Нужны: Go ≥ 1.26, Android NDK, git.
# Использование:  scripts/build-wdtt.sh [каталог-с-клоном]
#
set -euo pipefail
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

WORK="${1:-$(mktemp -d)/wdtt}"
NDK="${ANDROID_NDK_HOME:-}"
if [[ -z "$NDK" ]]; then
  SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/AppData/Local/Android/Sdk}}"
  NDK="$(ls -d "$SDK"/ndk/* 2>/dev/null | sort -V | tail -1)"
fi
[[ -d "$NDK" ]] || { echo "ОШИБКА: не найден Android NDK (задайте ANDROID_NDK_HOME)" >&2; exit 1; }
HOST="$(ls "$NDK/toolchains/llvm/prebuilt" | head -1)"
BIN="$NDK/toolchains/llvm/prebuilt/$HOST/bin"
EXT=""; [[ "$HOST" == windows* ]] && EXT=".cmd"

# Метка v1.5.0 (5 декабря 2026) — та же, что wdttCommit в desktop/build.gradle.kts. Сменить: WDTT_REF=<sha|tag>.
WDTT_REF="${WDTT_REF:-3c5ccb6ae0e80c04a81c5177e4e2d8eb0d4cc649}"
if [[ ! -d "$WORK/.git" ]]; then
  git init -q "$WORK"
  git -C "$WORK" remote add origin https://github.com/SpaceNeuroX/proxy-turn-vk-android.git
fi
git -C "$WORK" fetch -q --depth 1 origin "$WDTT_REF"
git -C "$WORK" checkout -q FETCH_HEAD
# Повторный запуск в тот же каталог: прошлая сборка уже применяла патч — возвращаем дерево к исходному.
git -C "$WORK" reset -q --hard HEAD
git -C "$WORK" clean -fdq
echo "    WDTT: $WDTT_REF ($(git -C "$WORK" rev-parse --short HEAD))"
cd "$WORK"

# Патч лежит в корне репозитория Hydra, пути в нём — от корня клона апстрима (go_client/…). Команда — go_client/cmd/wdtt:
# логика клиента в пакете `wdtt`, чтобы тот же код работал внутри процесса на iOS (ios/Bridge/hydrawdtt).
git apply --whitespace=nowarn "$REPO/scripts/wdtt-hydra.patch"
cd go_client

export CGO_ENABLED=1 GOOS=android GOFLAGS=-mod=mod CGO_LDFLAGS="-Wl,-z,max-page-size=16384"
build() { # abi goarch cc
  echo "==> $1"
  mkdir -p "$REPO/app/libs/wdtt/$1"
  GOARM=7 GOARCH="$2" CC="$BIN/$3$EXT" go build -trimpath -ldflags="-s -w -checklinkname=0" \
    -o "$REPO/app/libs/wdtt/$1/libwdtt.so" ./cmd/wdtt
}
build arm64-v8a   arm64 aarch64-linux-android21-clang
build armeabi-v7a arm   armv7a-linux-androideabi21-clang
build x86_64      amd64 x86_64-linux-android21-clang
build x86         386   i686-linux-android21-clang
echo "Готово: app/libs/wdtt/*/libwdtt.so"
