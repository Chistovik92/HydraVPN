#!/usr/bin/env bash
#
# Ядро sing-box для Android (0.8.6): libbox.aar из исходников форка hiddify/hiddify-sing-box (ветка v5),
# закреплённого коммитом в desktop/build.gradle.kts (val hiddifyCommit), → app/libs/libbox.aar.
# Так же собирает CI (.github/workflows/android.yml). iOS — ios/Bridge/build.sh.
#
# У форка тот же путь модуля github.com/sagernet/sing-box, поэтому он заменяет исходный sing-box один к одному;
# база — 1.15.0-alpha.16, сверх того — протоколы и транспорты Hiddify (см. docs/versions/0.8.6.md).
# Правка REALITY (SagerNet/sing-box#4520) с 1.14.5 в апстриме — не нужна.
#
# Рядом кладутся app/libs/libbox.aar.version (строка версии, вшитая в ядро) и libbox.aar.patch (метка для
# release.sh: UPSTREAM-FIXED — патч не накладывается).
#
# Нужны: Go 1.27, Android NDK, git. 15 подмодулей форка (replace/…) скачиваются сами.
# Использование:  scripts/build-libbox.sh [каталог-для-исходников]
#
set -euo pipefail
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SING_BOX_VERSION="$(sed -n 's/^val singBoxVersion = "\([^"]*\)".*/\1/p' "$REPO/desktop/build.gradle.kts" | head -1)"
HIDDIFY_COMMIT="$(sed -n 's/^val hiddifyCommit = "\([^"]*\)".*/\1/p' "$REPO/desktop/build.gradle.kts" | head -1)"
[[ -n "$SING_BOX_VERSION" && -n "$HIDDIFY_COMMIT" ]] || { echo "ОШИБКА: нет singBoxVersion/hiddifyCommit в desktop/build.gradle.kts" >&2; exit 1; }
WORK="${1:-$(mktemp -d)}/sing-box"

NDK="${ANDROID_NDK_HOME:-}"
if [[ -z "$NDK" ]]; then
  SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/AppData/Local/Android/Sdk}}"
  NDK="$(ls -d "$SDK"/ndk/* 2>/dev/null | sort -V | tail -1)"
fi
[[ -d "$NDK" ]] || { echo "ОШИБКА: не найден Android NDK (задайте ANDROID_NDK_HOME)" >&2; exit 1; }
export ANDROID_NDK_HOME="$NDK"

rm -rf "$WORK"
# Полная история ветки v5: закреплённый коммит может отставать от вершины, а
# `git fetch origin <короткий-SHA>` отклоняется сервером («couldn't find remote ref»).
git -c advice.detachedHead=false clone -q --branch v5 https://github.com/hiddify/hiddify-sing-box "$WORK"
if [[ "$(git -C "$WORK" rev-parse HEAD)" != "$HIDDIFY_COMMIT" ]]; then
  git -C "$WORK" -c advice.detachedHead=false checkout -q "$HIDDIFY_COMMIT"
fi
[[ "$(git -C "$WORK" rev-parse HEAD)" == "$HIDDIFY_COMMIT" ]] || { echo "ОШИБКА: не получен коммит $HIDDIFY_COMMIT" >&2; exit 1; }
git -C "$WORK" submodule update -q --init --depth 1
# Версия вшивается коротким хешем — по ней release.sh проверяет, что в AAR ядро нужного коммита.
SHORT="${HIDDIFY_COMMIT:0:7}"
[[ "$SING_BOX_VERSION" == "hiddify-$SHORT" ]] || {
    echo "ОШИБКА: singBoxVersion '$SING_BOX_VERSION' не соответствует hiddify-$SHORT (коммит $HIDDIFY_COMMIT)" >&2; exit 1; }
echo "==> hiddify-sing-box $SHORT (hiddify/hiddify-sing-box, ветка v5), $(go version)"

# Начиная с b6df084 форк перешёл с sagernet/gomobile на sagernet/sing-ffi:
# генерируем Kotlin-привязки и 4 ABI из ffi.json инструментом `go tool sing-ffi`.
# Закреплённые go.mod/go.sum (sing-ffi v0.1.0-beta.10) и конфиг с исключениями
# несовместимых с Hydra API лежат рядом со скриптом.
cp "$REPO/scripts/sing-box-ffi.json" "$WORK/experimental/libbox/ffi.json"
cp "$REPO/scripts/sing-box-ffi.go.mod" "$WORK/go.mod"
cp "$REPO/scripts/sing-box-ffi.go.sum" "$WORK/go.sum"
# sing-ffi v0.1.0-beta.10 не принимает func() в экспортируемых методах и не позволяет
# записывать один и тот же тип одновременно record и object (FindConnectionOwner).
# Правка нужна только для Android-сборки libbox.aar; iOS-патчи (ios-errno-hygiene.patch,
# ios-gobind-ptr.patch) применяются в ios/Bridge/build.sh и здесь не трогаются.
python3 - "$WORK" <<'PY'
import os, sys
root = sys.argv[1]
dns = os.path.join(root, "experimental", "libbox", "dns.go")
s = open(dns, encoding="utf-8").read()
s = s.replace("""func (c *ExchangeContext) OnCancel(callback func()) {
	go func() {
		<-c.context.Done()
		callback()
	}()
}

""", "")
open(dns, "w", encoding="utf-8", newline="\n").write(s)
for rel in ["experimental/libbox/platform.go", "experimental/libbox/connection_owner_android.go",
            "experimental/libbox/connection_owner_darwin.go"]:
    fp = os.path.join(root, rel)
    s = open(fp, encoding="utf-8").read()
    s = s.replace("(ipProtocol int32, sourceAddress string, sourcePort int32, destinationAddress string, destinationPort int32) (*ConnectionOwner, error)",
                  "(ipProtocol int32, sourceAddress string, sourcePort int32, destinationAddress string, destinationPort int32) (ConnectionOwner, error)")
    open(fp, "w", encoding="utf-8", newline="\n").write(s)
PY
# Hydra Android FFI: sing-ffi не создаёт авто-конструктор для NetworkInterfaceIterator
# (у типа приватные поля entries/index), а service.go вызывает rawInterfaces.Next()
# без проверки на nil. Экспортируем конструктор явно и пересобираем привязки.
python3 - "$WORK" <<'PY'
import os, sys
fp = os.path.join(sys.argv[1], "experimental", "libbox", "platform.go")
s = open(fp, encoding="utf-8").read()
if "func NewNetworkInterfaceIterator(" not in s:
    s += """
// Hydra Android FFI: sing-ffi не генерирует конструктор для NetworkInterfaceIterator,
// так как у типа есть приватные поля entries/index. Экспортируем его явно, чтобы
// Kotlin-мост мог передать список системных сетевых интерфейсов в Go-ядро.
func NewNetworkInterfaceIterator(entries []NetworkInterface) *NetworkInterfaceIterator {
	return &NetworkInterfaceIterator{entries: entries}
}
"""
    open(fp, "w", encoding="utf-8", newline="\n").write(s)
PY
cd "$WORK"
export GOFLAGS=-mod=mod
# sing-ffi требует Kotlin 2.2 для компиляции привязок; в приложении Kotlin 2.0.20, поэтому
# котлин-компилятор можно запустить с -language-version 2.0 через обёртку kotlinc.
sing_ffi=(go tool sing-ffi build experimental/libbox/ffi.json \
  --set "VERSION=$SING_BOX_VERSION" \
  --set "OUT=$REPO/app/libs" \
  --platform android-main)
"${sing_ffi[@]}"
printf '%s\n' "$SING_BOX_VERSION" > "$REPO/app/libs/libbox.aar.version"
# Маркер для release.sh: REALITY-патч не накладывается (фикс в апстриме с 1.14.5, в форке он тоже есть).
printf 'UPSTREAM-FIXED\n' > "$REPO/app/libs/libbox.aar.patch"
echo "==> app/libs/libbox.aar (hiddify-sing-box $SING_BOX_VERSION, коммит $HIDDIFY_COMMIT)"
