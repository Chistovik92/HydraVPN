#!/usr/bin/env bash
#
# Зеркало сторонних сборок для Hydra: sing-box, Xray-core, OpenFlux (ПК/Classic) и libXray (Android).
# Архивы sing-box (0.8.6) в апстриме не публикуются: их собирает scripts/build-core.sh прямо в mirror/
# (форк hiddify-sing-box; исходный sing-box 1.14.7 остаётся только для Windows 7 в Classic).
# Апстрим удаляет релизы (Xray v26.10.10 и v26.10.17 пропали), и сборка прежней версии перестаёт скачиваться. Скрипт берёт
# закреплённые версии и SHA-256 из desktop/build.gradle.kts и scripts/fetch-libxray.sh, скачивает файлы, сверяет хеши и кладёт их
# в каталог mirror/ под именами, которые ждут сборка ПК (`Xray-<версия>-<архив>.zip`) и fetch-libxray.sh (`libxray-android-<версия>.zip`).
#
# По умолчанию ничего не публикует. С --publish загружает файлы в релиз `deps` репозитория (создаёт его, если нет) — это публичное
# действие, делается только по команде владельца.   Использование:  scripts/mirror-deps.sh [--publish]
#
set -euo pipefail
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
GH_REPO="${GH_REPO:-Chistovik92/HydraVPN}"
OUT="$REPO/mirror"
GH="${GH:-$(command -v gh || true)}"
if [[ -z "$GH" && -f "/mnt/c/Program Files/GitHub CLI/gh.exe" ]]; then GH="/mnt/c/Program Files/GitHub CLI/gh.exe"; fi
[[ -n "$GH" ]] || { echo "Не найден gh. Укажите GH=/полный/путь/gh.exe" >&2; exit 2; }
mkdir -p "$OUT"
depsMirrorUrl="https://github.com/$GH_REPO/releases/download/deps"
export GH_TOKEN="${GH_TOKEN:-$("$GH" auth token 2>/dev/null || true)}"; [[ -n "$GH_TOKEN" ]] || unset GH_TOKEN

fetch() {   # url имя sha256
  local url="$1" name="$2" sha="$3"
  if [[ -f "$OUT/$name" && "$(sha256sum "$OUT/$name" | cut -d' ' -f1)" == "$sha" ]]; then echo "уже есть: $name"; return; fi
  echo "==> $url"
  curl -fL --retry 4 --retry-delay 3 -o "$OUT/$name" "$url"
  [[ "$(sha256sum "$OUT/$name" | cut -d' ' -f1)" == "$sha" ]] || { echo "ОШИБКА: SHA-256 $name не совпал с закреплённым" >&2; rm -f "$OUT/$name"; exit 1; }
}

# sing-box для Desktop (сборка форка hiddify-sing-box — scripts/build-core.sh) и Classic (Linux — тот же форк,
# Windows 7 — исходный sing-box 1.14.7). У форка релизов нет, всё берётся из общего релиза deps.
SING_VERSION="$(sed -n 's/^val singBoxVersion = "\([^"]*\)".*/\1/p' "$REPO/desktop/build.gradle.kts")"
[[ -n "$SING_VERSION" ]] || { echo "не нашёл singBoxVersion" >&2; exit 1; }
SING_CLASSIC_VERSION="$(sed -n 's/^val singBoxClassicVersion = "\([^"]*\)".*/\1/p' "$REPO/desktop/build.gradle.kts")"
[[ -n "$SING_CLASSIC_VERSION" ]] || { echo "не нашёл singBoxClassicVersion" >&2; exit 1; }
while read -r archive sha; do
  name="sing-box-$SING_VERSION-$archive"
  fetch "$depsMirrorUrl/$name" "$name" "$sha"
done < <(sed -n '/^val coreArchives/,/^)/p' "$REPO/desktop/build.gradle.kts" | sed -n 's/.*CoreArchive("[^"]*", "\([^"]*\)", "\([0-9a-f]\{64\}\)").*/\1 \2/p')
# Классические сборки: singBoxAsset в classicTargets записан с $singBoxVersion или $singBoxClassicVersion.
while IFS= read -r line; do
  asset="$(printf '%s' "$line" | sed -E 's/.*"(sing-box-[^"]*)", "([0-9a-f]{64})".*/\1/; s/\$singBoxVersion/'"$SING_VERSION"'/g; s/\$singBoxClassicVersion/'"$SING_CLASSIC_VERSION"'/g')"
  sha="$(printf '%s' "$line" | sed -n -E 's/.*"([0-9a-f]{64})".*/\1/p')"
  [[ -n "$sha" ]] || continue
  fetch "$depsMirrorUrl/$asset" "$asset" "$sha"
done < <(grep -E '^\s*"sing-box-' "$REPO/desktop/build.gradle.kts")

# Xray-core для ПК: строки вида  "windows-x64" to ("windows-64" to "<sha256>"),
XRAY_VERSION="$(sed -n 's/^val xrayVersion = "\([^"]*\)".*/\1/p' "$REPO/desktop/build.gradle.kts")"
[[ -n "$XRAY_VERSION" ]] || { echo "не нашёл xrayVersion" >&2; exit 1; }
while read -r suffix sha; do
  fetch "https://github.com/XTLS/Xray-core/releases/download/v$XRAY_VERSION/Xray-$suffix.zip" "Xray-$XRAY_VERSION-$suffix.zip" "$sha"
done < <(sed -n '/^val xrayArchives/,/^)/p' "$REPO/desktop/build.gradle.kts" | sed -n 's/.*" to ("\([a-z0-9-]*\)" to "\([0-9a-f]\{64\}\)").*/\1 \2/p')

# Classic Xray (32 бита и legacy Windows 7).
while read -r asset sha; do
  fetch "https://github.com/XTLS/Xray-core/releases/download/v$XRAY_VERSION/$asset" "Xray-$XRAY_VERSION-${asset#Xray-}" "$sha"
done < <(sed -n '/^val classicTargets/,/^)/p' "$REPO/desktop/build.gradle.kts" | sed -n 's/^[[:space:]]*"\(Xray-[^"]*\)", "\([0-9a-f]\{64\}\)",.*/\1 \2/p')

# OpenFlux: готовые бинари Desktop и Classic Linux ARMv7.
OF_VERSION="$(sed -n 's/^val openFluxVersion = "\([^"]*\)".*/\1/p' "$REPO/desktop/build.gradle.kts")"
[[ -n "$OF_VERSION" ]] || { echo "не нашёл openFluxVersion" >&2; exit 1; }
while read -r asset sha; do
  fetch "https://github.com/p1neappleXpress/OpenFlux/releases/download/v$OF_VERSION/$asset" "OpenFlux-$OF_VERSION-$asset" "$sha"
done < <(sed -n '/^val openFluxBinaries/,/^)/p' "$REPO/desktop/build.gradle.kts" | sed -n 's/.*" to ("\([^"]*\)" to "\([0-9a-f]\{64\}\)").*/\1 \2/p')
while read -r asset sha; do
  fetch "https://github.com/p1neappleXpress/OpenFlux/releases/download/v$OF_VERSION/$asset" "OpenFlux-$OF_VERSION-$asset" "$sha"
done < <(sed -n '/^val classicTargets/,/^)/p' "$REPO/desktop/build.gradle.kts" | sed -n 's/.*openFlux = "\([^"]*\)" to "\([0-9a-f]\{64\}\)".*/\1 \2/p')

# zapret2 (0.8.6): готовые бинари релиза zapret2 — только Windows; на остальных платформах задача downloadZapret2 их не берёт.
ZAP2_VERSION="$(sed -n 's/^val zapret2Version = "\([^"]*\)".*/\1/p' "$REPO/desktop/build.gradle.kts")"
ZAP2_SHA="$(sed -n 's/^val zapret2Sha = "\([^"]*\)".*/\1/p' "$REPO/desktop/build.gradle.kts")"
[[ -n "$ZAP2_VERSION" && ${#ZAP2_SHA} -eq 64 ]] || { echo "не нашёл zapret2Version / zapret2Sha" >&2; exit 1; }
fetch "https://github.com/bol-van/zapret2/releases/download/v$ZAP2_VERSION/zapret2-v$ZAP2_VERSION.zip" "zapret2-v$ZAP2_VERSION.zip" "$ZAP2_SHA"

# zapret (0.8.6-b2): готовые бинари релиза bol-van/zapret — второй пакетный движок, тоже только Windows.
ZAP1_VERSION="$(sed -n 's/^val zapretVersion = "\([^"]*\)".*/\1/p' "$REPO/desktop/build.gradle.kts")"
ZAP1_SHA="$(sed -n 's/^val zapretSha = "\([^"]*\)".*/\1/p' "$REPO/desktop/build.gradle.kts")"
[[ -n "$ZAP1_VERSION" && ${#ZAP1_SHA} -eq 64 ]] || { echo "не нашёл zapretVersion / zapretSha" >&2; exit 1; }
fetch "https://github.com/bol-van/zapret/releases/download/v$ZAP1_VERSION/zapret-v$ZAP1_VERSION.zip" "zapret-v$ZAP1_VERSION.zip" "$ZAP1_SHA"

# libXray для Android
LV="$(sed -n 's/^LIBXRAY_VERSION="\([^"]*\)".*/\1/p' "$REPO/scripts/fetch-libxray.sh")"
LS="$(sed -n 's/^LIBXRAY_SHA256="\([^"]*\)".*/\1/p' "$REPO/scripts/fetch-libxray.sh")"
fetch "https://github.com/XTLS/libXray/releases/download/v$LV/libxray-android.zip" "libxray-android-$LV.zip" "$LS"

echo; ls -l "$OUT"
if [[ "${1:-}" == "--publish" ]]; then
  "$GH" release view deps -R "$GH_REPO" >/dev/null 2>&1 || "$GH" release create deps -R "$GH_REPO" --prerelease --title "Зеркало сторонних сборок" \
    --notes "Копии закреплённых сторонних сборок (sing-box, Xray-core, OpenFlux, libXray) на случай, если апстрим удалит релиз. SHA-256 — в desktop/build.gradle.kts и scripts/fetch-libxray.sh. Не для установки."
  files=("$OUT"/*)
  if [[ "$GH" == *.exe ]] && command -v wslpath >/dev/null 2>&1; then
    for i in "${!files[@]}"; do files[$i]="$(wslpath -w "${files[$i]}")"; done
  fi
  "$GH" release upload deps -R "$GH_REPO" --clobber "${files[@]}"
  echo "Опубликовано в релиз deps репозитория $GH_REPO"
else
  echo "Ничего не опубликовано (запустите с --publish по команде владельца)."
fi
