#!/usr/bin/env bash
# Проверяет, что файл — Android PIE executable нужного ABI, а не JNI/shared library.
# Использование: bash scripts/check-trusttunnel-elf.sh <abi> <file> [llvm-readelf]
set -euo pipefail

fail() { echo "TrustTunnel ELF: $*" >&2; exit 1; }
[[ $# -ge 2 && $# -le 3 ]] || fail "использование: <abi> <file> [llvm-readelf]"
ABI="$1"
FILE="$2"
READELF="${3:-}"
if [[ -z "$READELF" ]]; then
  READELF="$(command -v llvm-readelf || command -v readelf || true)"
fi
if [[ -z "$READELF" ]]; then
  NDK="${ANDROID_NDK_HOME:-}"
  if [[ -z "$NDK" ]]; then
    SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
    [[ -z "$SDK" ]] || NDK="$(ls -d "$SDK"/ndk/* 2>/dev/null | sort -V | tail -1)"
  fi
  [[ -z "$NDK" ]] || READELF="$(find "$NDK/toolchains/llvm/prebuilt" -type f \( -name 'llvm-readelf' -o -name 'llvm-readelf.exe' \) -print -quit 2>/dev/null)"
fi
[[ -n "$READELF" ]] || fail "нужен llvm-readelf/readelf или Android NDK"
[[ -f "$FILE" ]] || fail "нет файла $FILE"

case "$ABI" in
  arm64-v8a) ELF_CLASS='ELF64'; ELF_MACHINE='AArch64' ;;
  armeabi-v7a) ELF_CLASS='ELF32'; ELF_MACHINE='ARM' ;;
  x86_64) ELF_CLASS='ELF64'; ELF_MACHINE='X86-64' ;;
  x86) ELF_CLASS='ELF32'; ELF_MACHINE='80386' ;;
  *) fail "неподдерживаемый ABI $ABI" ;;
esac

HEADERS="$("$READELF" -h "$FILE")" || fail "не удалось прочитать ELF header $FILE"
PROGRAM_HEADERS="$("$READELF" -l "$FILE")" || fail "не удалось прочитать program headers $FILE"
DYNAMIC="$("$READELF" -d "$FILE")" || fail "не удалось прочитать dynamic section $FILE"

grep -q "Class:.*$ELF_CLASS" <<< "$HEADERS" || fail "$ABI: неверный ELF class"
grep -q "Type:.*DYN" <<< "$HEADERS" || fail "$ABI: нужен PIE executable (ET_DYN)"
grep -q "Machine:.*$ELF_MACHINE" <<< "$HEADERS" || fail "$ABI: неверная ELF machine"
grep -q 'INTERP' <<< "$PROGRAM_HEADERS" || fail "$ABI: shared library без PT_INTERP, а не executable"
if grep -q '(SONAME)' <<< "$DYNAMIC"; then
  fail "$ABI: shared library с SONAME, а не executable"
fi
