#!/usr/bin/env bash
#
# Сборка нативного TrustTunnel-клиента (TrustTunnelClient, Apache-2.0) для Android:
#   app/libs/trusttunnel/<abi>/libtrusttunnel.so   (arm64-v8a, armeabi-v7a, x86_64, x86)
#
# Подпроцесс запускается из nativeLibraryDir как `trusttunnel_client --config <toml>`
# в режиме SOCKS5 (см. app/.../TrustTunnelCore.kt, shared TrustTunnelArgs).
#
# Предпосылки (см. upstream platform/android/README.md):
#   Python 3.13+, CMake >= 3.24, Go >= 1.18.3, Ninja, Rust/cargo + cargo-ndk,
#   Android SDK 35+, Android NDK 29.0.14206865, ANDROID_HOME/ANDROID_NDK_HOME.
# Conan и Python-зависимости ставятся в venv внутри чекаута.
# Бинарь называем libtrusttunnel.so, чтобы Android распаковал его в nativeLibraryDir.
#
# Проверка: ./scripts/build-trusttunnel.sh ; затем пересобрать app (native flavor).
set -euo pipefail
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

WORK="${1:-$(mktemp -d)/TrustTunnelClient}"
TRUSTTUNNEL_REF="${TRUSTTUNNEL_REF:-v1.3.0}"
TRUSTTUNNEL_COMMIT="${TRUSTTUNNEL_COMMIT:-232f151ea9864849a422666f1ce73ddc1bb4de3a}"
PYTHON="${PYTHON:-python3}"
NDK="${ANDROID_NDK_HOME:-}"
if [[ -z "$NDK" ]]; then
  SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/AppData/Local/Android/Sdk}}"
  NDK="$(ls -d "$SDK"/ndk/* 2>/dev/null | sort -V | tail -1)"
fi
[[ -d "$NDK" ]] || { echo "Ошибка: нет Android NDK 29.0.14206865 (задайте ANDROID_NDK_HOME)" >&2; exit 1; }
[[ "$(sed -n 's/^Pkg.Revision = //p' "$NDK/source.properties")" == "29.0.14206865" ]] || {
  echo "Ошибка: нужен Android NDK 29.0.14206865 (задайте ANDROID_NDK_HOME)" >&2
  exit 1
}

command -v "$PYTHON" >/dev/null || { echo "Нужен python3.13+" >&2; exit 1; }
"$PYTHON" -c 'import sys; assert sys.version_info >= (3, 13), sys.version'
command -v cmake   >/dev/null || { echo "Нужен cmake 3.24+" >&2; exit 1; }
command -v go      >/dev/null || { echo "Нужен go 1.18.3+" >&2; exit 1; }
command -v ninja   >/dev/null || { echo "Нужен ninja" >&2; exit 1; }
command -v cargo   >/dev/null || { echo "Нужен Rust 1.95 и cargo" >&2; exit 1; }
command -v git     >/dev/null || { echo "Нужен git" >&2; exit 1; }
# Git CLI учитывает системные proxy на Windows; libgit2 в cargo в этой среде может не достучаться до GitHub.
export CARGO_NET_GIT_FETCH_WITH_CLI="${CARGO_NET_GIT_FETCH_WITH_CLI:-true}"
cargo ndk --version >/dev/null || { echo "Нужен cargo-ndk (cargo install cargo-ndk --locked)" >&2; exit 1; }
for TARGET in aarch64-linux-android armv7-linux-androideabi x86_64-linux-android i686-linux-android; do
  rustc --print target-libdir --target "$TARGET" >/dev/null 2>&1 || {
    echo "Ошибка: нет Rust target $TARGET (rustup target add $TARGET)" >&2
    exit 1
  }
done

if [[ "${TRUSTTUNNEL_SKIP_GIT:-0}" != "1" ]]; then
  if [[ ! -d "$WORK/.git" ]]; then
    git init -q "$WORK"
    git -C "$WORK" remote add origin https://github.com/TrustTunnel/TrustTunnelClient.git
  fi
  git -C "$WORK" fetch -q --depth 1 origin "$TRUSTTUNNEL_REF"
  git -C "$WORK" checkout -q FETCH_HEAD
fi
[[ "$(git -C "$WORK" rev-parse HEAD)" == "$TRUSTTUNNEL_COMMIT" ]] || {
  echo "Ошибка: TrustTunnelClient HEAD не совпадает с закреплённым $TRUSTTUNNEL_COMMIT" >&2
  exit 1
}
echo "    TrustTunnelClient: $TRUSTTUNNEL_REF ($TRUSTTUNNEL_COMMIT)"

# Android adapter по умолчанию строит только JNI shared library. Нам нужен именно
# CLI executable. Setup wizard на Android не собирается и не используется Hydra;
# убираем его unresolved symbol из Android CLI вместо опасного игнорирования ошибок линковки.
"$PYTHON" - "$WORK" <<'PY'
from pathlib import Path
import sys

root = Path(sys.argv[1])
gradle = root / "platform/android/lib/build.gradle.kts"
text = gradle.read_text(encoding="utf-8")
old = 'targets += "trusttunnel_android"'
new = 'targets += "trusttunnel_client"'
if old in text:
    if text.count(old) != 1:
        raise SystemExit(f"Unexpected target declarations in {gradle}")
    gradle.write_bytes(text.replace(old, new).encode())
elif new not in text:
    raise SystemExit(f"Expected {old!r} in {gradle}")

source = root / "trusttunnel/src/trusttunnel_client.cpp"
text = source.read_text(encoding="utf-8")
old_include = '#include "trusttunnel_client_ffi.h"'
new_include = '''#ifndef __ANDROID__
#include "trusttunnel_client_ffi.h"
#endif'''
if new_include not in text:
    if text.count(old_include) != 1:
        raise SystemExit(f"Unexpected client FFI includes in {source}")
    text = text.replace(old_include, new_include)

old = '''    if (argc > 1 && std::strcmp(argv[1], "--setup-wizard") == 0) {
        std::string setup_args;
        for (int i = 2; i < argc; ++i) {
            setup_args.append(argv[i]);
            setup_args.push_back('\\0');
        }
        return trusttunnel_client_run_setup_wizard(setup_args.data(), setup_args.size());
    }
'''
new = '''#ifndef __ANDROID__
    if (argc > 1 && std::strcmp(argv[1], "--setup-wizard") == 0) {
        std::string setup_args;
        for (int i = 2; i < argc; ++i) {
            setup_args.append(argv[i]);
            setup_args.push_back('\\0');
        }
        return trusttunnel_client_run_setup_wizard(setup_args.data(), setup_args.size());
    }
#endif
'''
if new not in text:
    if text.count(old) != 1:
        raise SystemExit(f"Unexpected setup wizard blocks in {source}")
    text = text.replace(old, new)
source.write_bytes(text.encode())

cmake = root / "trusttunnel/CMakeLists.txt"
text = cmake.read_text(encoding="utf-8")
old = '''if (NOT ANDROID)
    add_library(trusttunnel_client_ffi STATIC IMPORTED GLOBAL)'''
new = '''if (ANDROID)
    target_link_libraries(trusttunnel_client trusttunnel_deeplink_ffi)
endif ()

if (NOT ANDROID)
    add_library(trusttunnel_client_ffi STATIC IMPORTED GLOBAL)'''
if new not in text:
    if text.count(old) != 1:
        raise SystemExit(f"Unexpected client FFI linkage in {cmake}")
    cmake.write_bytes(text.replace(old, new).encode())

bootstrap = root / "scripts/bootstrap_conan_deps.py"
text = bootstrap.read_text(encoding="utf-8")
old = "subprocess.run([os.path.join("
new = 'subprocess.run(["bash", os.path.join('
if old in text:
    if text.count(old) != 2:
        raise SystemExit(f"Unexpected Conan export calls in {bootstrap}")
    bootstrap.write_bytes(text.replace(old, new).encode())
elif text.count(new) != 2:
    raise SystemExit(f"Expected two Conan export calls in {bootstrap}")
PY

# Conan-зависимости (upstream): только внутри чекаута, без глобальной установки.
(
  cd "$WORK"
  "$PYTHON" -m venv env
  # shellcheck disable=SC1091
  source env/bin/activate 2>/dev/null || source env/Scripts/activate
  python -m pip install -q -r requirements.txt 'conan~=2.12'
  if [[ "${SKIP_CONAN_BOOTSTRAP:-0}" != "1" ]]; then
    python scripts/bootstrap_conan_deps.py
  fi
  cd platform/android

  CMAKE_HOME="$(cd "$(dirname "$(command -v cmake)")/.." && pwd)"
  if command -v cygpath >/dev/null; then
    CMAKE_HOME="$(cygpath -m "$CMAKE_HOME")"
  fi
  if [[ -f local.properties ]]; then
    grep -v '^cmake.dir=' local.properties > local.properties.tmp || true
    mv local.properties.tmp local.properties
  fi
  printf 'cmake.dir=%s\n' "$CMAKE_HOME" >> local.properties

  rm -rf lib/.cxx lib/build/intermediates/cxx
  ./gradlew :lib:externalNativeBuildRelease -PttClientVersion="${TRUSTTUNNEL_REF#v}" --no-daemon --console=plain
)

READELF="$(find "$NDK/toolchains/llvm/prebuilt" -type f \( -name 'llvm-readelf' -o -name 'llvm-readelf.exe' \) -print -quit)"
STRIP="$(find "$NDK/toolchains/llvm/prebuilt" -type f \( -name 'llvm-strip' -o -name 'llvm-strip.exe' \) -print -quit)"
[[ -n "$READELF" && -n "$STRIP" ]] || { echo "Ошибка: llvm-readelf/llvm-strip не найдены в NDK" >&2; exit 1; }

# Копируем только exact CLI target и применяем тот же ELF gate, что и релиз.
ABIS="arm64-v8a armeabi-v7a x86_64 x86"
for ABI in $ABIS; do
  mapfile -t FOUND < <(find "$WORK/platform/android/lib/.cxx" "$WORK/platform/android/lib/build/intermediates/cxx" \
    -type f -path "*/$ABI/*" -name 'trusttunnel_client' 2>/dev/null | sort -u)
  [[ "${#FOUND[@]}" -eq 1 ]] || {
    echo "Ошибка: для $ABI найдено ${#FOUND[@]} trusttunnel_client вместо одного" >&2
    exit 1
  }

  bash "$REPO/scripts/check-trusttunnel-elf.sh" "$ABI" "${FOUND[0]}" "$READELF"

  DEST="$REPO/app/libs/trusttunnel/$ABI/libtrusttunnel.so"
  mkdir -p "$(dirname "$DEST")"
  cp "${FOUND[0]}" "$DEST.tmp"
  "$STRIP" --strip-unneeded "$DEST.tmp"
  bash "$REPO/scripts/check-trusttunnel-elf.sh" "$ABI" "$DEST.tmp" "$READELF"
  mv "$DEST.tmp" "$DEST"
  echo "    -> app/libs/trusttunnel/$ABI/libtrusttunnel.so"
done
echo "Готово: собраны и проверены исполняемые trusttunnel_client для четырёх ABI."
