#!/usr/bin/env bash
#
# Сборка клиента Slipstream (github.com/EndPositive/slipstream v0.1.1, Apache-2.0) для мобильных платформ.
#
#   scripts/build-slipstream-mobile.sh android [рабочий-каталог]
#       → app/libs/slipstream/<abi>/libslipstream.so (arm64-v8a, armeabi-v7a, x86_64, x86).
#         Это ИСПОЛНЯЕМЫЙ файл (PIE): приложение запускает его подпроцессом из nativeLibraryDir
#         (см. SlipstreamCore), как libopenflux.so и libciadpi.so.
#
#   scripts/build-slipstream-mobile.sh ios [рабочий-каталог]
#       → ios/Frameworks/SlipstreamNative.xcframework (статическая библиотека: iOS arm64 +
#         Simulator arm64/x86_64, заголовок HydraSlipstream.h). Только macOS с Xcode: в расширении
#         Packet Tunnel нельзя запускать подпроцессы, клиент живёт в процессе туннеля.
#
# Исходники берутся по фиксированным коммитам и собираются напрямую (без meson/cmake): списки файлов
# повторяют meson.build Slipstream, CMakeLists.txt picoquic и picotls. Патч scripts/slipstream-hydra-mobile.patch
# (единственное изменение чужого кода) добавляет к клиенту:
#   --tcp-listen-address — слушатель на 127.0.0.1, невидимый из LAN;
#   остановку из другого потока и повторный запуск в одном процессе (библиотека в туннеле iOS);
#   привязку QUIC-сокета к физическому интерфейсу (IP_BOUND_IF, только Apple), чтобы пакеты самого
#   клиента не заворачивались в его же туннель.
#
# Криптография — только minicrypto picotls (cifra + micro-ecc): PTLS_WITHOUT_FUSION, PTLS_WITHOUT_OPENSSL.
# Сборка upstream (release.yml) идёт с OpenSSL и fusion; fusion требует x86-64 AVX2/AES и на ARM всё равно
# не работает, а OpenSSL Hydra в мобильные сборки не добавляет.
#
# Нужны: git и Android NDK (android) или Xcode (ios).
set -euo pipefail
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MODE="${1:-android}"
WORK="${2:-$(mktemp -d)/slipstream-mobile}"
PATCH="$REPO/scripts/slipstream-hydra-mobile.patch"
[[ -f "$PATCH" ]] || { echo "ОШИБКА: нет $PATCH" >&2; exit 1; }

# Фиксированные версии: метка v0.1.1, её подмодули и picotls из CMake форка picoquic.
SLIPSTREAM_REF="${SLIPSTREAM_REF:-397850b16e70a52513269134b2c7b9aa13a56745}"
PICOQUIC_REF="${PICOQUIC_REF:-2ee2ecd189354791e15cc1ff9db86e4e4b8eba10}"
PICOTLS_REF="${PICOTLS_REF:-5a4461d8a3948d9d26bf861e7d90cb80d8093515}"
mkdir -p "$WORK"
S="$WORK/slipstream"; PQ="$WORK/picoquic"; PT="$WORK/picotls"

fetch_at() { # url sha dir
  local url="$1" sha="$2" dir="$3"
  if [[ ! -d "$dir/.git" ]]; then
    mkdir -p "$dir"
    git init -q "$dir"
    git -C "$dir" remote add origin "$url"
  fi
  git -C "$dir" fetch -q --depth 1 origin "$sha" 2>/dev/null || git -C "$dir" fetch -q origin
  git -c core.autocrlf=false -C "$dir" checkout -q --force FETCH_HEAD
  echo "    $(basename "$dir"): $sha"
}

prepare() {
  fetch_at https://github.com/EndPositive/slipstream.git "$SLIPSTREAM_REF" "$S"
  fetch_at https://github.com/EndPositive/slipstream-picoquic.git "$PICOQUIC_REF" "$PQ"
  fetch_at https://github.com/h2o/picotls.git "$PICOTLS_REF" "$PT"
  # extern/* — подмодули slipstream: коммиты из его дерева. cifra и micro-ecc входят в дерево picotls.
  local extern
  [[ -d "$PT/deps/cifra/src" && -f "$PT/deps/micro-ecc/uECC.c" ]] || { echo "ОШИБКА: в picotls нет deps/cifra и deps/micro-ecc" >&2; exit 1; }
  extern="$(git -C "$S" ls-tree HEAD extern/)"
  fetch_at https://github.com/spc476/SPCDNS.git "$(awk '$NF == "extern/SPCDNS" { print $3 }' <<<"$extern")" "$S/extern/SPCDNS"
  fetch_at https://github.com/EndPositive/lua-resty-base-encoding.git "$(awk '$NF == "extern/lua-resty-base-encoding" { print $3 }' <<<"$extern")" "$S/extern/lua-resty-base-encoding"
  fetch_at https://github.com/Dugy/quick_arg_parser.git "$(awk '$NF == "extern/quick_arg_parser" { print $3 }' <<<"$extern")" "$S/extern/quick_arg_parser"
  git -C "$S" apply --check "$PATCH" 2>/dev/null || { echo "ОШИБКА: патч не применяется к $SLIPSTREAM_REF" >&2; exit 1; }
  git -C "$S" apply "$PATCH"
  echo "    patch: scripts/slipstream-hydra-mobile.patch"
}

set_sources() {  # после prepare(): glob по picoquic/*.c требует наличия исходников
CLIENT_SOURCES=(
  "$S/src/slipstream_client.c" "$S/src/slipstream_sockloop.c" "$S/src/slipstream_utils.c"
  "$S/src/slipstream_inline_dots.c" "$S/extern/lua-resty-base-encoding/base32.c"
  "$S/extern/SPCDNS/src/codec.c" "$S/extern/SPCDNS/src/mappings.c"
  "$S/extern/SPCDNS/src/netsimple.c" "$S/extern/SPCDNS/src/output.c"
)
PICOQUIC_SOURCES=()
for f in "$PQ"/picoquic/*.c; do
  case "$(basename "$f")" in
    picoquic_ptls_openssl.c|picoquic_mbedtls.c|winsockloop.c|sim_link.c) ;;
    *) PICOQUIC_SOURCES+=("$f") ;;
  esac
done
PICOTLS_SOURCES=()
for f in hpke picotls pembase64 cifra/x25519 cifra/chacha20 cifra/aes128 cifra/aes256 cifra/random \
          minicrypto-pem uecc asn1 ffx; do
  PICOTLS_SOURCES+=("$PT/lib/$f.c")
done
for f in aes blockwise chacha20 chash curve25519 drbg hmac gcm gf128 modes poly1305 sha256 sha512; do
  PICOTLS_SOURCES+=("$PT/deps/cifra/src/$f.c")
done
PICOTLS_SOURCES+=("$PT/deps/micro-ecc/uECC.c")
}

# SLIPSTREAM_DEBUG=1 — диагностическая сборка: трассировка picoquic в журнал (DBG_PRINTF), без strip,
# результат в <рабочий-каталог>/build/libslipstream-debug-<abi>.so, app/libs не трогается.
DBG="${SLIPSTREAM_DEBUG:-0}"
INCLUDES=()
DEFINES=(-DPTLS_WITHOUT_FUSION -DPTLS_WITHOUT_OPENSSL)
# В обычной сборке трассировка picoquic вырезана; в диагностической клиент пишет её в stderr.
[[ "$DBG" != "1" ]] && DEFINES+=(-DDISABLE_DEBUG_PRINTF)
CFLAGS=""
UECC_FLAGS=""

# compile <cc> <out-dir> <sources...> → объекты с уникальными именами (по одному на строку).
compile() {
  local cc="$1" out="$2"; shift 2
  mkdir -p "$out"
  local src obj
  for src in "$@"; do
    obj="$out/$(echo "${src#"$WORK"/}" | tr '/' '_').o"
    if [[ ! -f "$obj" || "$src" -nt "$obj" ]]; then
      # -std=gnu11 — только для C; единственный C++ файл (CLI) собирается с стандартом clang по умолчанию.
      local std="-std=gnu11"; [[ "$src" == *.cpp ]] && std=""
      # 32-битный ARM: asm_arm.inc в uECC написан под GNU as («.syntax divided»), встроенный ассемблер
      # NDK его не принимает. uECC позволяет задать платформу снаружи — берём переносимый C (медленнее,
      # только для этой архитектуры; на arm64, x86 и x86_64 ассемблер собирается как есть).
      [[ "$src" == *uECC.c ]] && std="$std $UECC_FLAGS"
      $cc "${DEFINES[@]}" "${INCLUDES[@]}" $std $CFLAGS -c "$src" -o "$obj" || { echo "ОШИБКА сборки: $src" >&2; exit 1; }
    fi
    echo "$obj"
  done
}

# Общие объекты для одного компилятора: клиент + picoquic + picotls (+ что передали).
build_objs() { # cc out extra...
  local cc="$1" out="$2"; shift 2
  compile "$cc" "$out" "${CLIENT_SOURCES[@]}" "${PICOQUIC_SOURCES[@]}" "${PICOTLS_SOURCES[@]}" "$@"
}

set_includes() {
  INCLUDES=(-I"$S/include" -I"$S/extern" -I"$S/extern/quick_arg_parser" -I"$S/extern/SPCDNS"
            -I"$S/extern/lua-resty-base-encoding" -I"$PQ/picoquic" -I"$PT/include" -I"$PT/deps/cifra/src"
            -I"$PT/deps/cifra/src/ext" -I"$PT/deps/micro-ecc" -I"$REPO/ios/SlipstreamNative/include")
}

android() {
  local NDK="${ANDROID_NDK_HOME:-}"
  if [[ -z "$NDK" ]]; then
    local sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/AppData/Local/Android/Sdk}}"
    NDK="$(ls -d "$sdk"/ndk/* 2>/dev/null | sort -V | tail -1)"
  fi
  [[ -d "$NDK" ]] || { echo "ОШИБКА: не найден Android NDK (задайте ANDROID_NDK_HOME)" >&2; exit 1; }
  local host bin ext=""
  host="$(ls "$NDK/toolchains/llvm/prebuilt" | head -1)"
  bin="$NDK/toolchains/llvm/prebuilt/$host/bin"
  [[ "$host" == windows* ]] && ext=".cmd"
  prepare
  set_sources
  set_includes
  local entry abi triple out
  local only="${SLIPSTREAM_ONLY:-}"   # необязательно: один ABI (например x86_64) для диагностической сборки
  local -a objs
  for entry in "arm64-v8a aarch64-linux-android" "armeabi-v7a armv7a-linux-androideabi" \
               "x86_64 x86_64-linux-android" "x86 i686-linux-android"; do
    abi="${entry%% *}"; triple="${entry##* }26"
    [[ -n "$only" && "$abi" != "$only" ]] && continue
    echo "==> $abi"
    out="$WORK/build/android-$abi"; [[ "$DBG" == "1" ]] && out="$out-debug"
    # 16 КБ страниц: -fPIC в каждом объекте и max-page-size=16384 у линкера (требование Google Play).
    CFLAGS="-O2 -fPIC -fPIE -fvisibility=hidden -ffunction-sections -fdata-sections -w"
    UECC_FLAGS=""; [[ "$abi" == "armeabi-v7a" ]] && UECC_FLAGS="-DuECC_PLATFORM=uECC_arch_other"
    local -a extra=("$S/src/slipstream_client_cli.cpp")
    if [[ "$DBG" == "1" ]]; then
      # Клиент открывает поток трассировки только под BUILD_LOGLIB (а это вся библиотека qlog). Для диагностики
      # достаточно конструктора, который направляет трассировку picoquic (DBG_PRINTF) в stderr.
      printf '%s\n' '#include <stdio.h>' 'extern void debug_printf_push_stream(FILE*);' \
        '__attribute__((constructor)) static void hydra_trace_init(void) { debug_printf_push_stream(stderr); }' > "$out/hydra-trace.c"
      extra+=("$out/hydra-trace.c")
    fi
    mapfile -t objs < <(build_objs "$bin/$triple-clang$ext" "$out/obj" "${extra[@]}")
    [[ ${#objs[@]} -gt 0 ]]
    local dest="$REPO/app/libs/slipstream/$abi/libslipstream.so"
    if [[ "$DBG" == "1" ]]; then
      dest="$WORK/build/libslipstream-debug-$abi.so"
    else
      mkdir -p "$REPO/app/libs/slipstream/$abi"
    fi
    # Список объектов — в response-файл: на Windows компилятор вызывается через .cmd-обёртку NDK, а cmd.exe
    # ограничивает командную строку 8191 символами (списка из ~75 объектов это почти достигает).
    printf '%s\n' "${objs[@]}" > "$out/link.rsp"
    "$bin/$triple-clang++$ext" "@$out/link.rsp" -o "$dest" \
      -pie -static-libstdc++ -Wl,-z,max-page-size=16384 -Wl,--gc-sections -Wl,--build-id=none -lm
    if [[ "$DBG" != "1" ]]; then
      "$bin/llvm-strip$( [[ -f "$bin/llvm-strip.exe" ]] && echo .exe )" --strip-unneeded "$dest"
    fi
  done
  if [[ "$DBG" == "1" ]]; then echo "Диагностическая сборка: $WORK/build/libslipstream-debug-<abi>.so"; return; fi
  (cd "$REPO/app/libs/slipstream" && sha256sum */libslipstream.so > SHA256SUMS)
  echo "Готово: app/libs/slipstream/<abi>/libslipstream.so, суммы — app/libs/slipstream/SHA256SUMS"
}

ios() {
  [[ "$(uname -s)" == "Darwin" ]] || { echo "ОШИБКА: ios собирается только на macOS с Xcode" >&2; exit 1; }
  local tool
  for tool in xcrun xcodebuild; do
    command -v "$tool" >/dev/null || { echo "ОШИБКА: нужен $tool" >&2; exit 1; }
  done
  prepare
  set_sources
  set_includes
  # Библиотека живёт в процессе расширения: клиент не ставит свои обработчики сигналов (в отличие от CLI на Android).
  DEFINES+=(-DSLIPSTREAM_NO_SIGNAL)
  local slice sdk arch out
  local -a objs
  for slice in "iphoneos arm64" "iphonesimulator arm64" "iphonesimulator x86_64"; do
    sdk="${slice%% *}"; arch="${slice##* }"
    echo "==> $sdk/$arch"
    out="$WORK/build/ios-$sdk-$arch"
    mkdir -p "$out/obj"
    # Платформа в LC_BUILD_VERSION должна соответствовать SDK: для симулятора это
    # IOSSIMULATOR (-miphonesimulator-version-min), иначе iphonesimulator/arm64 получит
    # идентификатор 'ios-arm64' и столкнётся с device/arm64 в -create-xcframework.
    local minflag="-mios-version-min=17.0"
    [[ "$sdk" == iphonesimulator ]] && minflag="-miphonesimulator-version-min=17.0"
    CFLAGS="-O2 -fPIC -arch $arch $minflag"
    # macOS поставляет bash 3.2 без mapfile; читаем построчно, сохраняя статус build_objs.
    objs=()
    local obj_list="$out/objs.txt"
    build_objs "xcrun -sdk $sdk clang" "$out/obj" "$REPO/ios/SlipstreamNative/hydra_slipstream_api.c" > "$obj_list"
    while IFS= read -r obj; do
      [[ -n "$obj" ]] && objs+=("$obj")
    done < "$obj_list"
    [[ ${#objs[@]} -gt 0 ]]
    xcrun ar rcs "$out/libslipstream.a" "${objs[@]}"
  done
  # Две библиотеки в xcframework: device arm64 и fat-симулятор (arm64 + x86_64).
  # lipo объединяет слайсы одной платформы IOSSIMULATOR — это допускается -create-xcframework;
  # device arm64 и simulator arm64 получают разные идентификаторы (ios-arm64 / ios-arm64-simulator).
  local fat="$WORK/build/ios-simulator.a"
  xcrun lipo -create -output "$fat" "$WORK/build/ios-iphonesimulator-arm64/libslipstream.a" \
    "$WORK/build/ios-iphonesimulator-x86_64/libslipstream.a"
  rm -rf "$REPO/ios/Frameworks/SlipstreamNative.xcframework"
  xcodebuild -create-xcframework \
    -library "$WORK/build/ios-iphoneos-arm64/libslipstream.a" -headers "$REPO/ios/SlipstreamNative/include" \
    -library "$fat" -headers "$REPO/ios/SlipstreamNative/include" \
    -output "$REPO/ios/Frameworks/SlipstreamNative.xcframework"
  echo "Готово: ios/Frameworks/SlipstreamNative.xcframework"
}

case "$MODE" in
  android) android ;;
  ios) ios ;;
  *) echo "Использование: $0 {android|ios} [рабочий-каталог]" >&2; exit 1 ;;
esac
