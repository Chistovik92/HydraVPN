#!/usr/bin/env bash
#
# Сборка клиента Slipstream (github.com/EndPositive/slipstream, v0.1.1, Apache-2.0) из исходников
# для ТЕКУЩЕЙ платформы. Нужно там, где апстрим не публикует готовых бинарей: Windows x64 и macOS.
# Linux x64/arm64 по-прежнему берут готовые бинари релиза (desktop/build.gradle.kts, downloadSlipstream).
#
#   scripts/build-slipstream.sh <каталог-результата> [рабочий-каталог]
#
# Результат: <каталог-результата>/slipstream-client(.exe). Рабочий каталог по умолчанию build/slipstream-src
# (клон + инструменты pip); его можно указать в .claude/tmp, чтобы не хранить инструменты в build/.
#
# Что сделано поверх апстрима (минимум, всё — файлы scripts/slipstream-*.patch, применяются к тегу v0.1.1):
#   1. scripts/slipstream-hydra.patch     — сборка клиентом MSVC (netsimple.c только для POSIX, статический CRT,
#                                           Winsock, путь к wincompat.h picotls) и заголовок совместимости для Windows:
#                                           pthread -> Win32-потоки, poll -> WSAPoll и т.п.
#                                           Плюс одно изменение для всех ОС: переменная SLIPSTREAM_LISTEN_ADDRESS
#                                           (Hydra задаёт 127.0.0.1 — слушатель недоступен из локальной сети).
#   2. scripts/slipstream-picoquic.patch  — picoquic/picotls под MSVC (ssize_t, цикл ожидания пакетов,
#                                           OpenSSL необязателен, wincompat.h).
# На Linux и macOS всё Windows-специфичное закрыто `#ifdef _WINDOWS` и в код не попадает.
#
# Инструменты: git, python 3 (pip: meson, ninja — ставятся в <рабочий-каталог>/pytools, без установки в систему).
# На Windows дополнительно нужны Build Tools Visual Studio с компонентом C++ (vswhere находит их сам, CMake — из них).
# На macOS CMake тоже берётся из pip (Homebrew не нужен).
# Без инструментов скрипт завершается с кодом 3 — сборка ПК (desktop/build.gradle.kts, buildSlipstream) в этом случае
# просто не кладёт клиента в пакет, как и для olcRTC.
set -euo pipefail

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
VERSION="v0.1.1"
COMMIT="397850b16e70a52513269134b2c7b9aa13a56745"
OUT="${1:?usage: build-slipstream.sh <output-dir> [work-dir]}"
WORK="${2:-$REPO/build/slipstream-src}"
SRC="$WORK/src"
TOOLS="$WORK/pytools"
export PYTHONPATH="$TOOLS"          # pip --target: пакеты лежат в корне, без него meson.exe их не найдёт

PY="${HYDRA_PYTHON:-}"
if [[ -z "$PY" ]]; then
  # python3 в Windows может быть заглушкой Microsoft Store (WindowsApps) — берём первый настоящий интерпретатор.
  for c in python3 python "py -3"; do
    if found=$($c -c 'import sys; print(sys.executable)' 2>/dev/null) && [[ -n "$found" && "$found" != *WindowsApps* ]]; then PY=$c; break; fi
  done
fi
[[ -n "$PY" ]] || { echo "build-slipstream: нет python" >&2; exit 3; }

# --- 1. Исходники: клон тега с подмодулями, коммит сверен, патчи применены один раз -------------------------------------
if [[ ! -d "$SRC/.git" ]]; then
  mkdir -p "$WORK"
  # core.autocrlf=false: файлы в LF на любой ОС, как в патчах.
  git -c core.autocrlf=false clone -q --recursive --depth 1 --branch "$VERSION" https://github.com/EndPositive/slipstream "$SRC" >/dev/null 2>&1
fi
HEAD_COMMIT="$(git -C "$SRC" rev-parse HEAD | tr -d '\r')"   # tr: на Windows вывод git попадает с CR
[[ "$HEAD_COMMIT" == "$COMMIT" ]] || { echo "build-slipstream: $SRC не на коммите $COMMIT" >&2; exit 1; }
# В апстриме meson_options.txt — символическая ссылка с текстом "meson.options"; при двух таких файлах meson
# останавливается с ошибкой. Удаляется здесь, а не патчем: в checkout без поддержки symlink git apply не удаляет ссылку.
rm -f "$SRC/meson_options.txt"
apply_in() { (cd "$1" && git -c core.autocrlf=false apply "${@:2}"); }   # файлы клона в LF — патчи применяются строго по байтам
if apply_in "$SRC" --check -R "$REPO/scripts/slipstream-hydra.patch" 2>/dev/null; then
  :
elif apply_in "$SRC" --check "$REPO/scripts/slipstream-hydra.patch" 2>/dev/null; then
  apply_in "$SRC" "$REPO/scripts/slipstream-hydra.patch"
else
  echo "build-slipstream: не удалось применить scripts/slipstream-hydra.patch" >&2; exit 1
fi
# Подмодуль picoquic: патч применяется к его собственному дереву.
PQ="$SRC/subprojects/picoquic"
if apply_in "$PQ" --check -R "$REPO/scripts/slipstream-picoquic.patch" 2>/dev/null; then
  :
elif apply_in "$PQ" --check "$REPO/scripts/slipstream-picoquic.patch" 2>/dev/null; then
  apply_in "$PQ" "$REPO/scripts/slipstream-picoquic.patch"
else
  echo "build-slipstream: не удалось применить scripts/slipstream-picoquic.patch" >&2; exit 1
fi

# --- 2. Инструменты: meson и ninja из pip в рабочий каталог --------------------------------------------------------------------------
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) OS=windows ;;
  Darwin) OS=darwin ;;
  *) OS=linux ;;
esac
if [[ $OS == windows ]]; then
  if [[ ! -x "$TOOLS/bin/meson.exe" ]]; then
    "$PY" -m pip install -q --disable-pip-version-check --target "$TOOLS" "meson==1.13.1" "ninja==1.13.2"
  fi
  MESON="$TOOLS/bin/meson.exe"
else
  if [[ ! -x "$TOOLS/bin/cmake" ]]; then
    "$PY" -m pip install -q --disable-pip-version-check --target "$TOOLS" "meson==1.13.1" "ninja==1.13.2" "cmake==3.31.6"
  fi
  MESON="$TOOLS/bin/meson"
  export PATH="$TOOLS/bin:$PATH"   # cmake и ninja из pip
fi

# --- 3. Сборка ------------------------------------------------------------------------------------------------------------------------
BUILD="$SRC/b-hydra"
if [[ $OS == windows ]]; then
  VSWHERE="/c/Program Files (x86)/Microsoft Visual Studio/Installer/vswhere.exe"
  [[ -x "$VSWHERE" ]] || { echo "build-slipstream: нет vswhere — не найдены Build Tools Visual Studio" >&2; exit 3; }
  VS="$("$VSWHERE" -latest -products '*' -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath | tr -d '\r')"
  [[ -n "$VS" && -f "$VS/VC/Auxiliary/Build/vcvars64.bat" ]] || { echo "build-slipstream: нет Build Tools Visual Studio с компонентом C++" >&2; exit 3; }
  VCVARS="$(cygpath -w "$VS/VC/Auxiliary/Build/vcvars64.bat")"
  CMAKE_W="$(cygpath -w "$VS/Common7/IDE/CommonExtensions/Microsoft/CMake/CMake/bin/cmake.exe")"
  [[ -f "$CMAKE_W" ]] || { echo "build-slipstream: в Build Tools нет компонента CMake" >&2; exit 3; }
  MESON_W="$(cygpath -w "$MESON")"
  # Всё выполняется из одного cmd-файла: meson должен видеть cl и cmake из окружения vcvars (Git Bash портит /c и пути).
  cat > "$WORK/msvc.cmd" <<EOF
@echo off
call "$VCVARS" >nul
set "PYTHONPATH=$(cygpath -w "$TOOLS")"
cd /d "$(cygpath -w "$SRC")"
if not exist "b-hydra\\build.ninja" (
  "$MESON_W" setup b-hydra --buildtype=release --warnlevel=0 -Ddefault_library=static --backend=ninja -Db_vscrt=mt -Dcpp_std=c++11 -Dc_std=c11 || exit /b 1
)
"$MESON_W" compile -C b-hydra slipstream-client
exit /b %errorlevel%
EOF
  cmd.exe //c "$(cygpath -w "$WORK/msvc.cmd")"
  BIN="$BUILD/slipstream-client.exe"
else
  # macOS: сборка без OpenSSL (picotls-minicrypto), как в Linux-релизах апстрима.
  if [[ ! -f "$BUILD/build.ninja" ]]; then
    "$MESON" setup "$BUILD" --buildtype=release --warnlevel=0 -Ddefault_library=static --backend=ninja -Dcpp_std=c++11 -Dc_std=c11
  fi
  "$MESON" compile -C "$BUILD" slipstream-client
  BIN="$BUILD/slipstream-client"
  strip -x "$BIN" || true
fi

# --- 4. Результат ---------------------------------------------------------------------------------------------------------------------
mkdir -p "$OUT"
cp -f "$BIN" "$OUT/"
"$PY" - "$OUT" "$(basename "$BIN")" <<'EOF'
import hashlib, os, sys
p = os.path.join(sys.argv[1], sys.argv[2])
print("slipstream-client", hashlib.sha256(open(p, "rb").read()).hexdigest(), os.path.getsize(p), "bytes")
EOF
