#!/usr/bin/env bash
#
# Сборка dnsproxy (github.com/AdguardTeam/dnsproxy, Apache-2.0) для Android — «Полный фильтр (dnsproxy)»,
# второй режим блокировки рекламы (0.8.7, план AdGuard, шаг 3; см. THIRD_PARTY_NOTICES.md).
#
#   scripts/build-dnsproxy-mobile.sh [рабочий-каталог]
#       → app/libs/dnsproxy/<abi>/libdnsproxy.so (arm64-v8a, armeabi-v7a, x86_64, x86).
#
# Как libopenflux.so и libslipstream.so, это ИСПОЛНЯЕМЫЙ файл: приложение запускает его подпроцессом из
# nativeLibraryDir (DnsProxySidecar) под UID приложения. Он слушает только 127.0.0.1 (обычный DNS), фильтрует
# запросы списком AdGuard DNS Filter и пересылает остальное в DNS-пресет пользователя; журнал запросов не ведёт.
#
# Исходники — метка релиза апстрима (не master), коммит закреплён ниже; патчей нет, код апстрима не меняется.
# Android-сборки требуют cgo (clang из NDK): без него go-линкер отказывается («requires external (cgo) linking»).
#
# Нужны: Go ≥ версии из go.mod апстрима (недостающую Go скачивает сам, GOTOOLCHAIN=auto), Android NDK, git.
# Go по умолчанию пишет кэш в профиль пользователя; чтобы всё осталось в дереве проекта, задайте GOCACHE/GOMODCACHE/GOPATH.
set -euo pipefail
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

WORK="${1:-$(mktemp -d)/dnsproxy}"
NDK="${ANDROID_NDK_HOME:-}"
if [[ -z "$NDK" ]]; then
  SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/AppData/Local/Android/Sdk}}"
  NDK="$(ls -d "$SDK"/ndk/* 2>/dev/null | sort -V | tail -1)"
fi
[[ -d "$NDK" ]] || { echo "ОШИБКА: не найден Android NDK (задайте ANDROID_NDK_HOME)" >&2; exit 1; }
HOST="$(ls "$NDK/toolchains/llvm/prebuilt" | head -1)"
BIN="$NDK/toolchains/llvm/prebuilt/$HOST/bin"
EXT=""; [[ "$HOST" == windows* ]] && EXT=".cmd"

# Метка v0.87.1 (7 декабря 2026) — та же, что dnsproxyVersion / dnsproxyCommit в desktop/build.gradle.kts.
# Сменить: DNSPROXY_REF=<sha|tag> (и обновить версии в THIRD_PARTY_NOTICES.md и desktop/build.gradle.kts).
DNSPROXY_REF="${DNSPROXY_REF:-ca821e3fcaf2f419712d7e23698ed66759dddc51}"
if [[ ! -d "$WORK/.git" ]]; then
  mkdir -p "$WORK"
  git init -q "$WORK"
  git -C "$WORK" remote add origin https://github.com/AdguardTeam/dnsproxy.git
fi
git -C "$WORK" fetch -q --depth 1 origin "$DNSPROXY_REF"
git -C "$WORK" checkout -q FETCH_HEAD
git -C "$WORK" reset -q --hard HEAD
git -C "$WORK" clean -fdq
echo "    dnsproxy: $DNSPROXY_REF ($(git -C "$WORK" rev-parse --short HEAD))"
cd "$WORK"

export CGO_ENABLED=1 GOOS=android CGO_LDFLAGS="-Wl,-z,max-page-size=16384"
build() { # abi goarch cc
  echo "==> $1"
  mkdir -p "$REPO/app/libs/dnsproxy/$1"
  GOARM=7 GOARCH="$2" CC="$BIN/$3$EXT" go build -trimpath -ldflags="-s -w" \
    -o "$REPO/app/libs/dnsproxy/$1/libdnsproxy.so" .
}
build arm64-v8a   arm64 aarch64-linux-android21-clang
build armeabi-v7a arm   armv7a-linux-androideabi21-clang
build x86_64      amd64 x86_64-linux-android21-clang
build x86         386   i686-linux-android21-clang
(cd "$REPO/app/libs/dnsproxy" && sha256sum */libdnsproxy.so > SHA256SUMS)
echo "Готово: app/libs/dnsproxy/<abi>/libdnsproxy.so, суммы — app/libs/dnsproxy/SHA256SUMS"
