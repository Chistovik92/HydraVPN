#!/usr/bin/env bash
#
# Выпуск релиза Hydra — все платформы.
#
# Смысл скрипта — сделать структурно невозможным выпуск неполного релиза.
#   * Android собирается ЗДЕСЬ (ключ подписи есть только локально): оба APK,
#     проверка, что внутри full-APK реально лежит ядро sing-box, и что подпись
#     не Android Debug. Предыстория — docs/HANDOFF.md, «Честные оговорки» (0.6.0).
#   * Тег + ЧЕРНОВИК релиза с APK. Тег запускает .github/workflows/release.yml:
#     Windows / Linux (x64, arm64) / macOS (arm64, x64) и серверные бинарники
#     собираются и проверяются на своих ОС, докладываются в черновик, и только
#     когда на месте КАЖДАЯ платформа — релиз публикуется. Иначе он так и
#     остаётся черновиком. iOS (с 0.8.7-b, по решению владельца для каждой версии)
#     собирается отдельным workflow .github/workflows/ios.yml и добавляется в релиз
#     отдельно, не блокируя публикацию остальных платформ.
#
# Использование:
#   scripts/release.sh                 # собрать, проверить, выпустить (со спросом)
#   scripts/release.sh --dry-run       # только собрать и проверить Android
#   scripts/release.sh --yes           # без интерактивного подтверждения
#   scripts/release.sh --no-wait       # не ждать сборки остальных платформ в CI
#   scripts/release.sh --notes FILE    # взять текст релиза из файла
#   scripts/release.sh --reissue-draft-tag # явно перенести тег ТОЛЬКО для черновика
#
set -euo pipefail

cd "$(dirname "$0")/.."

DRY_RUN=0
ASSUME_YES=0
WAIT=1
NOTES_FILE=""
REISSUE_DRAFT=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    --dry-run) DRY_RUN=1; shift ;;
    --yes|-y)  ASSUME_YES=1; shift ;;
    --no-wait) WAIT=0; shift ;;
    --notes)   NOTES_FILE="${2:-}"; shift 2 ;;
    --reissue-draft-tag) REISSUE_DRAFT=1; shift ;;
    *) echo "Неизвестный аргумент: $1" >&2; exit 2 ;;
  esac
done

step() { printf '\n==> %s\n' "$*"; }
err()  { printf '\nОШИБКА: %s\n' "$*" >&2; exit 1; }


# unzip в Git Bash Windows отсутствует (машина владельца, релизы 0.8.5-b2+):
# печатаем запись архива фолбэком через python zipfile (бинарно, stdout).
zip_entry() { # <архив> <запись> -> stdout; unzip, иначе python
  local zipf="$1" entry="$2"
  if command -v unzip >/dev/null 2>&1; then
    unzip -p "$zipf" "$entry"
  else
    python - "$zipf" "$entry" <<'PYEOF'
import os, sys, zipfile
# Читатель (grep -q) может закрыться после первого совпадения, не дочитав запись до конца.
# Это нормальная ситуация, а не ошибка: без обработки BrokenPipeError и с pipefail в скрипте
# успешная проверка libwg-go.so выглядела как провал (dry-run 0.8.7-a). stderr при этом уводим
# в /dev/null, иначе Python повторно упадёт при закрытии stdout на выходе.
try:
    with zipfile.ZipFile(sys.argv[1]) as z:
        sys.stdout.buffer.write(z.read(sys.argv[2]))
        sys.stdout.buffer.flush()
except BrokenPipeError:
    devnull = os.open(os.devnull, os.O_WRONLY)
    os.dup2(devnull, sys.stdout.fileno())
PYEOF
  fi
}
# --- 1. Версия ----------------------------------------------------------------
VERSION="$(sed -n 's/.*versionName *= *"\([^"]*\)".*/\1/p' app/build.gradle.kts | head -1)"
[[ -n "$VERSION" ]] || err "не удалось прочитать versionName из app/build.gradle.kts"
TAG="v$VERSION"
STUB_APK="Hydra-stub-$VERSION.apk"

echo "Релиз Hydra $VERSION (тег $TAG)"
echo "Платформы: Android (здесь), Windows, Linux x64/arm64, macOS arm64/x64 (в CI); iOS — отдельный workflow"

# --- 2. Предполётные проверки ------------------------------------------------
step "Предполётные проверки"

EXPECTED_LIBBOX_VERSION="$(sed -n 's/^val singBoxVersion = "\([^"]*\)".*/\1/p' desktop/build.gradle.kts | head -1)"
[[ -n "$EXPECTED_LIBBOX_VERSION" ]] || err "не удалось прочитать singBoxVersion из desktop/build.gradle.kts"

[[ -f app/libs/libbox.aar ]] || err \
"нет app/libs/libbox.aar — full-APK будет нерабочим.
       Соберите ядро по docs/BUILD.md (раздел 2.1) или положите готовый .aar."
# 0.8.2-b: libbox — с правкой REALITY (SagerNet/sing-box#4520); метку пишет scripts/build-libbox.sh.
# 1.14.5 (0.8.4-rc2): фикс вошёл в апстрим — метка тогда UPSTREAM-FIXED, патч не накладывается.
LIBBOX_PATCH="$(tr -d '\r' < scripts/sing-box-reality-mlkem.patch | sha256sum | cut -d' ' -f1)"
LIBBOX_MARK="$(cat app/libs/libbox.aar.patch 2>/dev/null)"
if [[ "$LIBBOX_MARK" == "$LIBBOX_PATCH" ]]; then
  echo "    libbox.aar на месте (с правкой REALITY)"
elif [[ "$LIBBOX_MARK" == "UPSTREAM-FIXED" ]]; then
  echo "    libbox.aar на месте (фикс REALITY #4520 в апстриме sing-box, патч не нужен)"
else
  err "app/libs/libbox.aar собран с чужой меткой патча REALITY — пересоберите: scripts/build-libbox.sh"
fi
LIBBOX_VERSION="$(tr -d '\r\n' < app/libs/libbox.aar.version 2>/dev/null || true)"
[[ "$LIBBOX_VERSION" == "$EXPECTED_LIBBOX_VERSION" ]] || err \
"app/libs/libbox.aar.version содержит '$LIBBOX_VERSION', ожидается sing-box $EXPECTED_LIBBOX_VERSION.
       Пересоберите: scripts/build-libbox.sh"
[[ "$(zip_entry app/libs/libbox.aar jni/arm64-v8a/libbox.so | grep -acF "$EXPECTED_LIBBOX_VERSION")" -ge 1 ]] || err \
"внутри app/libs/libbox.aar не найдена версия sing-box $EXPECTED_LIBBOX_VERSION — AAR устарел или собран не из закреплённого тега.
       Пересоберите: scripts/build-libbox.sh"
echo "    libbox.aar: sing-box $EXPECTED_LIBBOX_VERSION (метка и встроенная версия совпадают)"

# Xray — штатное второе ядро: без libXray.aar переключатель «Xray Core» в настройках неактивен
# (так вышли 0.6.x–0.7.2, пока ядро не было собрано).
[[ -f app/libs/libXray.aar ]] || err \
"нет app/libs/libXray.aar — в full-APK не будет ядра Xray.
       Соберите его по docs/BUILD.md (раздел 2.2) или положите готовый .aar."
# Xray в AAR — тот же коммит, что закреплён в scripts/fetch-libxray.sh (и у ПК): иначе уедет старое ядро (как OpenFlux в 0.7.8).
XRAY_COMMIT="$(sed -n 's/^LIBXRAY_XRAY_COMMIT="\([0-9a-f]*\)".*/\1/p' scripts/fetch-libxray.sh | head -1)"
zip_entry app/libs/libXray.aar jni/arm64-v8a/libgojni.so | grep -ac "xtls/xray-core.*$XRAY_COMMIT" >/dev/null || err \
"в app/libs/libXray.aar не Xray-core $XRAY_COMMIT — ядро устарело.
       Обновите: scripts/fetch-libxray.sh"
echo "    libXray.aar на месте (Xray-core $XRAY_COMMIT)"

# AmneziaWG — версия ядра закреплена в scripts/build-awg.sh; до 0.8.2-a4 в выпуски уходил v3.1.20260814 вместо закреплённого.
AWG_GO="$(sed -n 's/^AWG_GO_VERSION="${AWG_GO_VERSION:-\([^}]*\)}".*/\1/p' scripts/build-awg.sh | head -1)"
for abi in arm64-v8a armeabi-v7a x86_64 x86; do
  [[ -f "app/libs/trusttunnel/$abi/libtrusttunnel.so" ]] || err \
"нет app/libs/trusttunnel/$abi/libtrusttunnel.so — TrustTunnel не попадёт в full-APK.
       Соберите: scripts/build-trusttunnel.sh"
  bash scripts/check-trusttunnel-elf.sh "$abi" "app/libs/trusttunnel/$abi/libtrusttunnel.so" || err \
"app/libs/trusttunnel/$abi/libtrusttunnel.so — не executable trusttunnel_client нужного ABI.
       Пересоберите: scripts/build-trusttunnel.sh"
  # 0.8.7: AmneziaWG — отдельный libwg-go.so на каждое издание. Каталог UAPI-сокета прошит в .so линкером
  # (/data/data/<пакет>/cache/amneziawg), и awgTurnOn обязан его создать: бинарник от чужого пакета собирается
  # без ошибок, но туннель не поднимается (EACCES). Поэтому сверяем и версию ядра, и пакет.
  for edition in "awg|ru.gidravpn.hydra|Hydra-Pro|scripts/build-awg.sh" "awg-lite|ru.gidravpn.hydralite|Hydra|EDITION=lite scripts/build-awg.sh"; do
    IFS='|' read -r dir pkg label build <<<"$edition"
    [[ -f "app/libs/$dir/$abi/libwg-go.so" ]] || err \
"нет app/libs/$dir/$abi/libwg-go.so — AmneziaWG не попадёт в full-APK ($label).
        Соберите: $build"
    grep -ac "amneziawg-go/v3@$AWG_GO" "app/libs/$dir/$abi/libwg-go.so" >/dev/null 2>&1 || err \
"в app/libs/$dir/$abi/libwg-go.so не amneziawg-go $AWG_GO — ядро AmneziaWG устарело ($label).
        Пересоберите: $build"
    grep -aqF "/data/data/$pkg/cache/amneziawg" "app/libs/$dir/$abi/libwg-go.so" || err \
"в app/libs/$dir/$abi/libwg-go.so каталог сокета прошит не для $pkg — это бинарник другого издания ($label).
        В таком APK AmneziaWG и WireGuard не подключатся. Пересоберите: $build"
  done
done
echo "    AmneziaWG: amneziawg-go $AWG_GO (свои libwg-go.so для Hydra-Pro и Hydra)"

[[ -f keystore.properties ]] || err \
"нет keystore.properties в корне проекта — без него release-сборка уйдёт
       неподписанной/подписанной debug-ключом (см. docs/HANDOFF.md, «Честные
       оговорки», и docs/BUILD.md раздел «Подпись релиза»)."
echo "    keystore.properties на месте"

# gh: PATH или стандартные места установки на Windows (Git Bash не всегда видит PATH).
GH="$(command -v gh || true)"
if [[ -z "$GH" ]]; then
  for p in "/c/Program Files/GitHub CLI/gh.exe" "/c/Program Files (x86)/GitHub CLI/gh.exe"; do
    [[ -f "$p" ]] && { GH="$p"; break; }
  done
fi
if [[ -z "$GH" ]] && command -v where.exe >/dev/null 2>&1; then
  GH="$(where.exe gh 2>/dev/null | head -1 | tr -d '\r' || true)"
fi
[[ -n "$GH" ]] || err "не найден gh CLI (нужен для публикации релиза)"
echo "    gh: $GH"

# Список файлов внутри APK: unzip, а на Windows без unzip — PowerShell.
apk_list() {
  if command -v unzip >/dev/null 2>&1; then
    unzip -Z1 "$1"
  elif command -v powershell >/dev/null 2>&1; then
    local win; win="$(cygpath -w "$1" 2>/dev/null || echo "$1")"
    powershell -NoProfile -Command "Add-Type -A System.IO.Compression.FileSystem; [IO.Compression.ZipFile]::OpenRead('$win').Entries | ForEach-Object { \$_.FullName }" | tr -d '\r'
  else
    err "нет ни unzip, ни powershell — нечем проверить содержимое APK"
  fi
}

if [[ -n "${GRADLE:-}" ]]; then :
elif [[ -f gradle/wrapper/gradle-wrapper.jar ]]; then GRADLE="./gradlew"
elif command -v gradle >/dev/null 2>&1; then GRADLE="gradle"
else err "нет ни gradle/wrapper/gradle-wrapper.jar, ни gradle в PATH (или задайте GRADLE=…; см. docs/BUILD.md)"
fi
echo "    сборщик: $GRADLE"

if [[ -n "$(git status --porcelain)" ]]; then
  err "рабочее дерево не чистое. Остальные платформы CI собирает из тега —
       всё, что должно попасть в релиз, должно быть закоммичено и запушено."
fi
git fetch -q origin
BRANCH="$(git rev-parse --abbrev-ref HEAD)"
if [[ "$VERSION" =~ -(a|b|rc)[0-9]*$ && "$BRANCH" != "master" ]]; then
  # Схема версий владельца (12.10.2026): альфа, бета и кандидат (X.Y.Z-a, -b, -rcN) выходят из своей ветки и в master не вливаются до проверки.
  [[ "$(git rev-parse HEAD)" == "$(git rev-parse "origin/$BRANCH" 2>/dev/null)" ]] || err \
"HEAD не совпадает с origin/$BRANCH — сначала запушьте ветку (CI соберёт тег именно отсюда)."
  echo "    дерево чистое, HEAD = origin/$BRANCH (пре-релиз $VERSION из ветки)"
else
  [[ "$(git rev-parse HEAD)" == "$(git rev-parse origin/master)" ]] || err \
"HEAD не совпадает с origin/master — сначала запушьте master (CI соберёт тег именно отсюда)."
  echo "    дерево чистое, HEAD = origin/master"
fi

# --- 2b. issue #58 (0.8.5-b): plugin resolve pre-flight ---------------------------
# UnknownPluginException on linux-x64/classic CI was a transient plugin-repository
# flake (the KSP marker exists on both Maven Central and the Plugin Portal). Warm-up
# retries with --refresh-dependencies also clear negative metadata-cache entries.
step "Plugin resolve pre-flight (issue #58)"
resolve_ok=0
for attempt in 1 2 3; do
  if [[ $attempt -eq 1 ]]; then
    "$GRADLE" help && resolve_ok=1
  else
    "$GRADLE" help --refresh-dependencies && resolve_ok=1
  fi
  [[ $resolve_ok -eq 1 ]] && break
  echo "    plugin resolve attempt $attempt/3 failed; retry in $((attempt * 30))s (issue #58)"
  [[ $attempt -lt 3 ]] && sleep $((attempt * 30))
done
[[ $resolve_ok -eq 1 ]] || err "Gradle plugin resolve failed 3 attempts (2-3 with --refresh-dependencies): check network / pluginManagement repositories (issue #58)"

# --- 3. Сборка Android --------------------------------------------------------
step "Тесты (включая миграции release) и lint"
"$GRADLE" :shared:testDebugUnitTest :shared:testReleaseUnitTest \
  :app:testProStubDebugUnitTest :app:testProStubReleaseUnitTest \
  :app:testLiteStubDebugUnitTest :app:testLiteStubReleaseUnitTest \
  :app:testProNativeDebugUnitTest :app:testProNativeReleaseUnitTest \
  :app:testLiteNativeDebugUnitTest :app:testLiteNativeReleaseUnitTest \
  :app:lintProStubDebug --stacktrace --stacktrace

step "Сборка stub-вариантов (Hydra-Pro и Hydra)"
"$GRADLE" :app:assembleProStubRelease :app:assembleLiteStubRelease

step "Сборка full-вариантов (native, с ядром sing-box)"
"$GRADLE" :app:assembleProNativeRelease :app:assembleLiteNativeRelease

# 0.7.2: full-APK — отдельный файл на каждую архитектуру (arm64-v8a, armeabi-v7a, x86_64, x86); stub — один (без ядра).
# 0.8.7: два продукта — Hydra-Pro (префикс Hydra-) и Hydra (префикс HydraLite-).
# Имена файлов: измерения флаворов два (edition + engine), поэтому AGP 8.5.2 склеивает их через дефис —
# app-pro-native-<abi>-release.apk (в имени задачи — без дефиса: assembleProNativeRelease). См. docs/BUILD.md.
ABIS=(arm64-v8a armeabi-v7a x86_64 x86)
SRC_STUB="app/build/outputs/apk/proStub/release/app-pro-stub-arm64-v8a-release.apk"
SRC_LITE_STUB="app/build/outputs/apk/liteStub/release/app-lite-stub-arm64-v8a-release.apk"
STUB_LITE_APK="HydraLite-stub-$VERSION.apk"
SRC_FULLS=()
FULL_APKS=()
SRC_LITE_FULLS=()
LITE_FULL_APKS=()
for abi in "${ABIS[@]}"; do
  src="app/build/outputs/apk/proNative/release/app-pro-native-$abi-release.apk"
  [[ -f "$src" ]] || err "full-APK ($abi) не собрался: $src"
  SRC_FULLS+=("$src")
  FULL_APKS+=("Hydra-full-$VERSION-$abi.apk")
  lite="app/build/outputs/apk/liteNative/release/app-lite-native-$abi-release.apk"
  [[ -f "$lite" ]] || err "HydraLite full-APK ($abi) не собрался: $lite"
  SRC_LITE_FULLS+=("$lite")
  LITE_FULL_APKS+=("HydraLite-full-$VERSION-$abi.apk")
done
[[ -f "$SRC_STUB" ]] || err "stub-APK не собрался: $SRC_STUB"
[[ -f "$SRC_LITE_STUB" ]] || err "HydraLite stub-APK не собрался: $SRC_LITE_STUB"

# --- 4. Главная проверка: внутри каждого full-APK реально есть ядро своей архитектуры ---
step "Проверка содержимого full-APK"

for i in "${!ABIS[@]}"; do
  abi="${ABIS[$i]}"
  for pair in "${SRC_FULLS[$i]}|Hydra-Pro" "${SRC_LITE_FULLS[$i]}|Hydra"; do
    src="${pair%%|*}"; product="${pair##*|}"
    [[ "$(apk_list "$src" | grep -cE "^lib/$abi/libbox\.so$" || true)" -ge 1 ]] || err \
"внутри $src нет lib/$abi/libbox.so.
       Это НЕ рабочая сборка — публикация отменена."
    [[ "$(apk_list "$src" | grep -cE '^assets/libxray\.dex$' || true)" -ge 1 ]] || err \
"внутри $src нет assets/libxray.dex — ядро Xray не встроено (нужен app/libs/libXray.aar).
       Это неполная сборка — публикация отменена."
    # 0.8.0-rc4: ядра-подпроцессы и AmneziaWG. ByeDPI (libciadpi.so) молча выпадал из APK с 0.7.17 по 0.8.0-rc3:
    # каталог app/libs/byedpi в git не хранится, а проверки не было — «Обход DPI» в выпущенных сборках не запускался.
    for lib in libciadpi.so libspoofdpi.so libopenflux.so libolcrtc.so libwg-go.so libtrusttunnel.so libdnsproxy.so; do
      [[ "$(apk_list "$src" | grep -cE "^lib/$abi/${lib//./\\.}$" || true)" -ge 1 ]] || err \
"внутри $src нет lib/$abi/$lib (нужен app/libs/<движок>/$abi/$lib, см. app/libs/README.md).
       Без него часть протоколов не работает — публикация отменена."
    done
    # 0.8.6: клиент WDTT — executable под все четыре ABI (scripts/build-wdtt.sh); ELF-структура проверяется как у TrustTunnel.
    [[ "$(apk_list "$src" | grep -cE "^lib/$abi/libwdtt\.so$" || true)" -ge 1 ]] || err \
"внутри $src нет lib/$abi/libwdtt.so (нужен app/libs/wdtt/$abi/libwdtt.so, см. scripts/build-wdtt.sh).
        Без него WDTT не работает — публикация отменена."
    WDTT_ELF="$(mktemp)"
    zip_entry "$src" "lib/$abi/libwdtt.so" > "$WDTT_ELF"
    bash scripts/check-trusttunnel-elf.sh "$abi" "$WDTT_ELF" || {
      rm -f "$WDTT_ELF"
      err "в $src лежит не executable клиента WDTT: lib/$abi/libwdtt.so"
    }
    rm -f "$WDTT_ELF"
    TT_ELF="$(mktemp)"
    zip_entry "$src" "lib/$abi/libtrusttunnel.so" > "$TT_ELF"
    bash scripts/check-trusttunnel-elf.sh "$abi" "$TT_ELF" || {
      rm -f "$TT_ELF"
      err "в $src лежит shared library вместо executable trusttunnel_client ($abi)"
    }
    rm -f "$TT_ELF"
    if apk_list "$src" | grep -E '^lib/[^/]+/' | grep -vqE "^lib/$abi/"; then
      err "в $src есть библиотеки чужой архитектуры — разделение по ABI не сработало"
    fi
    # 0.8.7: AmneziaWG — в APK должен лежать libwg-go.so своего издания (каталог сокета прошит под пакет).
    case "$product" in
      Hydra-Pro) want_pkg="ru.gidravpn.hydra" ;;
      *)         want_pkg="ru.gidravpn.hydralite" ;;
    esac
    zip_entry "$src" "lib/$abi/libwg-go.so" | grep -aqF "/data/data/$want_pkg/cache/amneziawg" || err \
"в $src лежит libwg-go.so чужого издания (нет пути /data/data/$want_pkg/cache/amneziawg).
       В таком APK AmneziaWG и WireGuard не подключатся — публикация отменена."
    size=$(stat -c %s "$src" 2>/dev/null || stat -f %z "$src")
    [[ "$size" -gt 15000000 ]] || err "$src подозрительно мал ($size Б) — ядро скорее всего не попало внутрь"
    echo "    $product $abi: ядро на месте, $((size / 1024 / 1024)) МБ"
  done
done

if apk_list "$SRC_STUB" | grep -q 'libbox\.so'; then
  err "в stub-APK оказался libbox.so — артефакты перепутаны, публикация отменена"
fi
if apk_list "$SRC_LITE_STUB" | grep -q 'libbox\.so'; then
  err "в HydraLite stub-APK оказался libbox.so — артефакты перепутаны, публикация отменена"
fi
# 0.8.7: в Hydra-Pro обязан быть код «Моих серверов», в Hydra (Lite) его и JSch быть не должно.
# Release-сборка проходит через R8 (isMinifyEnabled): имена классов ru.gidravpn.hydra.proservers.* переименовываются,
# и искать имя пакета в DEX бессмысленно. В 0.8.7-a так чуть не уехал Pro без «Моих серверов»: экран MyServersScreen
# никто не вызывал, R8 выбросил весь модуль панелей как недостижимый, а проверка по имени пакета этого не видела.
# Признаки, переживающие R8:
#  - com.jcraft.jsch — имена сохранены правилом `-keep class com.jcraft.jsch.**` (app/proguard-rules.pro), а зависимость
#    подключена только для Pro (proImplementation);
#  - строковые литералы модуля панелей — R8 их не переименовывает; выброшен код — нет и литералов;
#  - mapping.txt R8 перечисляет классы, реально вошедшие в сборку.
# Строка может оказаться в любом classes*.dex (в release R8 сливает всё в один, в debug их больше двадцати), поэтому
# проверяем все DEX сразу, без распаковки: unzip -p по маске либо python zipfile.
PANEL_MARKS=('/opt/remnawave' '/panel/api/clients/add' '/opt/hiddify-manager')
apk_dex_has() { # <apk> <строка-ascii> -> 0, если строка есть хотя бы в одном classes*.dex
  if command -v unzip >/dev/null 2>&1; then
    unzip -p "$1" 'classes*.dex' 2>/dev/null | grep -aqF -- "$2"
  else
    # MSYS_NO_PATHCONV: Git Bash превращает аргумент, начинающийся с "/", в Windows-путь
    # ('/opt/remnawave' -> 'C:/Program Files/Git/opt/remnawave'), и маркер в DEX не находился,
    # а проверка «Lite чиста» из-за этого всегда была истинной. Без флага — только не в bash.
    MSYS_NO_PATHCONV=1 python - "$1" "$2" <<'PYEOF'
import sys, zipfile
needle = sys.argv[2].encode()
with zipfile.ZipFile(sys.argv[1]) as z:
    hit = any(needle in z.read(n) for n in z.namelist() if n.startswith("classes") and n.endswith(".dex"))
sys.exit(0 if hit else 1)
PYEOF
  fi
}
for apk in "$SRC_STUB" "${SRC_FULLS[@]}"; do
  apk_dex_has "$apk" 'com/jcraft/jsch' || err "в $apk нет JSch — код «Моих серверов» не попал в сборку. Это не Hydra-Pro."
  for m in "${PANEL_MARKS[@]}"; do
    apk_dex_has "$apk" "$m" || err "в $apk нет строки '$m' — модуль панелей выброшен из release-сборки (R8 считает его недостижимым:
        экран «Мои серверы» не открывается). См. MyServersReachabilityGuardTest. Публикация отменена."
  done
done
for apk in "$SRC_LITE_STUB" "${SRC_LITE_FULLS[@]}"; do
  for needle in 'com/jcraft/jsch' "${PANEL_MARKS[@]}"; do
    if apk_dex_has "$apk" "$needle"; then
      err "в $apk оказался код «Моих серверов» ($needle) — разделение изданий нарушено"
    fi
  done
done
# mapping.txt R8: классы модуля панелей входят в сборку Hydra-Pro и не входят в Hydra (Lite).
for v in proStubRelease proNativeRelease liteStubRelease liteNativeRelease; do
  map="app/build/outputs/mapping/$v/mapping.txt"
  [[ -f "$map" ]] || err "нет $map — нечем проверить, какие классы вошли в release-сборку"
  n="$(grep -c '^ru\.gidravpn\.hydra\.proservers\.' "$map" || true)"
  case "$v" in
    pro*) [[ "$n" -ge 1 ]] || err "$map: нет классов ru.gidravpn.hydra.proservers — модуль панелей выброшен из release-сборки. Публикация отменлена." ;;
    *)    [[ "$n" -eq 0 ]] || err "$map: $n классов модуля панелей — в Hydra (Lite) их быть не должно" ;;
  esac
done
echo "    stub чист от ядра (как и ожидался); Hydra-Pro содержит код «Моих серверов» (JSch, литералы панелей, mapping), Hydra (Lite) — нет"

# --- 4b. Проверка: подпись — не Android Debug ---------------------------------
# История: релизы 0.5.1–0.6.1 уходили с автосгенерированным debug-ключом
# (assembleXxxDebug вместо assembleXxxRelease) — apksigner показывал
# "CN=Android Debug". У debug-ключа на каждой машине своё значение, поэтому
# случайное возвращение к debug-сборке ломает обновление для всех, у кого
# уже стоит правильно подписанная версия. Проверяем все сборки.
step "Проверка подписи (не должна быть Android Debug)"

APKSIGNER="$(command -v apksigner || true)"
if [[ -z "$APKSIGNER" && -n "${ANDROID_HOME:-}" ]]; then
  APKSIGNER="$(ls -1 "$ANDROID_HOME"/build-tools/*/apksigner* 2>/dev/null | sort -V | tail -1 || true)"
fi

if [[ -z "$APKSIGNER" ]]; then
  echo "    ВНИМАНИЕ: apksigner не найден — подпись НЕ проверена автоматически." >&2
  echo "    Проверьте вручную: apksigner verify --print-certs ${SRC_FULLS[0]}" >&2
else
  for apk in "${SRC_FULLS[@]}" "$SRC_STUB" "${SRC_LITE_FULLS[@]}" "$SRC_LITE_STUB"; do
    CERT_DN="$("$APKSIGNER" verify --print-certs "$apk" 2>/dev/null | grep 'certificate DN' | head -1)"
    if [[ "$CERT_DN" == *"Android Debug"* ]]; then
      err "$apk подписан debug-ключом (Android Debug) — это не релизная подпись.
       Проверьте keystore.properties и signingConfig в app/build.gradle.kts."
    fi
    [[ -n "$CERT_DN" ]] || err "$apk: не удалось определить подпись — файл не подписан?"
  done
  echo "    все сборки подписаны релизным ключом (не Android Debug)"

  # 0.8.7: у изданий свои ключи. Сверяем сертификат каждого APK с его keystore (keytool -exportcert):
  # Pro — со свойствами без префикса, Lite — с lite.*. Без lite.* Lite подписан ключом Pro (как до разделения)
  # и сверяется с ним же. Ловит и подмену ключей: Lite под ключом Pro выглядит «не Debug», но обновлять
  # установленную Hydra им будет нельзя.
  ks_prop() { sed -n "s/^$1[[:space:]]*=[[:space:]]*//p" keystore.properties | head -1 | tr -d '\r'; }
  # keytool берём из JAVA_HOME (как и обёртка gradlew): дефолтный java в PATH может быть не тот JDK.
  KEYTOOL="$(command -v keytool || true)"
  if [[ -z "$KEYTOOL" && -n "${JAVA_HOME:-}" ]]; then
    KEYTOOL="$(ls -1 "$JAVA_HOME"/bin/keytool* 2>/dev/null | head -1 || true)"
  fi
  [[ -n "$KEYTOOL" ]] || err "keytool не найден — нечем сверить сертификаты APK с keystore (задайте JAVA_HOME на JDK 17)."
  # keytool -exportcert отдаёт DER-сертификат; его SHA-256 и печатает apksigner в «certificate SHA-256 digest».
  check_apk_signer() { # <apk> <keystore-путь> <пароль> <alias> -> 0, если сертификат APK = сертификату ключа <alias> из этого хранилища
    local apk="$1" ks="$2" pw="$3" alias="$4" want got
    [[ -r "$ks" ]] || { err "$apk: не найден keystore $ks (keystore.properties)"; return 1; }
    want="$("$KEYTOOL" -exportcert -keystore "$ks" -storepass "$pw" -alias "$alias" 2>/dev/null \
            | sha256sum | cut -d' ' -f1)"
    [[ "$want" =~ ^[0-9a-f]{64}$ ]] || { err "$apk: не удалось прочитать ключ из $ks (пароль или keyAlias)"; return 1; }
    got="$("$APKSIGNER" verify --print-certs "$apk" 2>/dev/null | grep 'certificate SHA-256 digest' | head -1 | awk '{print $NF}')"
    [[ -n "$got" ]] || { err "$apk: не удалось получить SHA-256 сертификата"; return 1; }
    if [[ "$got" != "$want" ]]; then
      err "$apk подписан не тем ключом: сертификат $got, а в $ks — $want.
       Обновление установленного приложения таким APK станет невозможным — публикация отменена."
    fi
  }
  for apk in "${SRC_FULLS[@]}" "$SRC_STUB"; do
    check_apk_signer "$apk" "$(ks_prop storeFile)" "$(ks_prop storePassword)" "$(ks_prop keyAlias)" || exit 1
  done
  for apk in "${SRC_LITE_FULLS[@]}" "$SRC_LITE_STUB"; do
    lite_ks="$(ks_prop lite.storeFile)"
    if [[ -n "$lite_ks" ]]; then
      check_apk_signer "$apk" "$lite_ks" "$(ks_prop lite.storePassword)" "$(ks_prop lite.keyAlias)" || exit 1
    else
      check_apk_signer "$apk" "$(ks_prop storeFile)" "$(ks_prop storePassword)" "$(ks_prop keyAlias)" || exit 1
    fi
  done
  echo "    сертификаты совпадают со своими keystore (Pro — Hydra.jks, Lite — HydraLite.jks)"
fi

# --- 5. Готовим ассеты --------------------------------------------------------
ALL_APKS=("${FULL_APKS[@]}" "${LITE_FULL_APKS[@]}" "$STUB_APK" "$STUB_LITE_APK")
for i in "${!ABIS[@]}"; do
  cp -f "${SRC_FULLS[$i]}" "${FULL_APKS[$i]}"
  cp -f "${SRC_LITE_FULLS[$i]}" "${LITE_FULL_APKS[$i]}"
done
cp -f "$SRC_STUB" "$STUB_APK"
cp -f "$SRC_LITE_STUB" "$STUB_LITE_APK"
trap 'rm -f "${ALL_APKS[@]}"' EXIT

if [[ $DRY_RUN -eq 1 ]]; then
  step "--dry-run: публикация пропущена"
  echo "    Android-проверки пройдены. Desktop проверяется в CI (desktop.yml), iOS — отдельно (ios.yml)."
  exit 0
fi

# --- 6. Тег + черновик релиза -------------------------------------------------
step "Выпуск $TAG"

if [[ $ASSUME_YES -eq 0 ]]; then
  read -r -p "    Ставим тег и создаём релиз на GitHub? [y/N] " answer
  [[ "$answer" =~ ^[YyДд]$ ]] || { echo "    отменено"; exit 0; }
fi

if [[ -z "$NOTES_FILE" ]]; then
  NOTES_FILE="$(mktemp)"
  cat > "$NOTES_FILE" <<EOF
## Hydra $VERSION

Что изменилось — см. [CHANGELOG.md](https://github.com/Chistovik92/HydraVPN/blob/$TAG/CHANGELOG.md).

> **⚠️ Windows: с версии 0.7.20 антивирус (например, Kaspersky: \`PDM:Trojan.Win32.Generic\`) может блокировать установку и \`Hydra.exe\`.** Это считаем ложным срабатыванием: код открыт, SHA-256 — в файлах релиза.
> На время установки отключите защиту или добавьте \`%LOCALAPPDATA%\\Hydra\` в исключения. Подробности и план исправления — [docs/versions/0.7.21.md](https://github.com/Chistovik92/HydraVPN/blob/master/docs/versions/0.7.21.md).

### Скачать — Hydra Pro (\`ru.gidravpn.hydra\`)
Полный клиент: «Мои серверы», установка панелей, AmneziaWG, все протоколы. Обновляется поверх установленной Hydra.
| Процессор | Windows | macOS | Debian, Ubuntu, Mint | Fedora, RHEL, openSUSE | Любой Linux | Android |
|---|---|---|---|---|---|---|
| x86-64 — Intel, AMD | [MSI](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/Hydra-desktop-$VERSION-windows-x64.msi) · [EXE](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/Hydra-desktop-$VERSION-windows-x64.exe) · [ZIP](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/Hydra-desktop-$VERSION-windows-x64-portable.zip) | [DMG](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/Hydra-desktop-$VERSION-macos-x64.dmg) | [DEB](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/Hydra-desktop-$VERSION-linux-x64.deb) | [RPM](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/Hydra-desktop-$VERSION-linux-x64.rpm) | [AppImage](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/Hydra-desktop-$VERSION-linux-x64.AppImage) · [tar.gz](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/Hydra-desktop-$VERSION-linux-x64.tar.gz) | [APK](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/Hydra-full-$VERSION-x86_64.apk) (эмуляторы, Chromebook) |
| ARM64 — Snapdragon, Apple Silicon, телефоны | | [DMG](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/Hydra-desktop-$VERSION-macos-arm64.dmg) · [iOS IPA](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/Hydra-ios-$VERSION-unsigned.ipa) | [DEB](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/Hydra-desktop-$VERSION-linux-arm64.deb) | [RPM](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/Hydra-desktop-$VERSION-linux-arm64.rpm) | [AppImage](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/Hydra-desktop-$VERSION-linux-arm64.AppImage) · [tar.gz](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/Hydra-desktop-$VERSION-linux-arm64.tar.gz) | [**APK**](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/Hydra-full-$VERSION-arm64-v8a.apk) (почти все телефоны) |
| x86 — 32-бит Intel, AMD | [ZIP Classic](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/Hydra-desktop-$VERSION-windows-x86-classic.zip) ¹ | | | | [tar.gz Classic](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/Hydra-desktop-$VERSION-linux-x86-classic.tar.gz) ¹ | [APK](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/Hydra-full-$VERSION-x86.apk) (старые планшеты, приставки) |
| ARM32 — приставки Android TV, Raspberry Pi | | | | | [tar.gz Classic](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/Hydra-desktop-$VERSION-linux-armv7-classic.tar.gz) ¹ | [APK](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/Hydra-full-$VERSION-armeabi-v7a.apk) |

### Скачать — Hydra Lite (\`ru.gidravpn.hydralite\`)
Только клиент, без «Моих серверов» и установки панелей. Ставится рядом с Hydra Pro (свои папка, данные, схема ссылок \`hydralite://\`, TUN и автозапуск).
| Процессор | Windows | macOS | Debian, Ubuntu, Mint | Fedora, RHEL, openSUSE | Любой Linux | Android |
|---|---|---|---|---|---|---|
| x86-64 — Intel, AMD | [MSI](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/HydraLite-desktop-$VERSION-windows-x64.msi) · [EXE](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/HydraLite-desktop-$VERSION-windows-x64.exe) · [ZIP](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/HydraLite-desktop-$VERSION-windows-x64-portable.zip) | [DMG](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/HydraLite-desktop-$VERSION-macos-x64.dmg) | [DEB](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/HydraLite-desktop-$VERSION-linux-x64.deb) | [RPM](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/HydraLite-desktop-$VERSION-linux-x64.rpm) | [AppImage](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/HydraLite-desktop-$VERSION-linux-x64.AppImage) · [tar.gz](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/HydraLite-desktop-$VERSION-linux-x64.tar.gz) | [APK](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/HydraLite-full-$VERSION-x86_64.apk) |
| ARM64 — Snapdragon, Apple Silicon, телефоны | | [DMG](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/HydraLite-desktop-$VERSION-macos-arm64.dmg) · [iOS IPA](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/HydraLite-ios-$VERSION-unsigned.ipa) | [DEB](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/HydraLite-desktop-$VERSION-linux-arm64.deb) | [RPM](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/HydraLite-desktop-$VERSION-linux-arm64.rpm) | [AppImage](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/HydraLite-desktop-$VERSION-linux-arm64.AppImage) · [tar.gz](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/HydraLite-desktop-$VERSION-linux-arm64.tar.gz) | [**APK**](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/HydraLite-full-$VERSION-arm64-v8a.apk) |
| x86 — 32-бит Intel, AMD | [ZIP Classic](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/HydraLite-desktop-$VERSION-windows-x86-classic.zip) ¹ | | | | [tar.gz Classic](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/HydraLite-desktop-$VERSION-linux-x86-classic.tar.gz) ¹ | [APK](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/HydraLite-full-$VERSION-x86.apk) |
| ARM32 — телефоны, приставки Android TV, Raspberry Pi | | | | | [tar.gz Classic](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/HydraLite-desktop-$VERSION-linux-armv7-classic.tar.gz) ¹ | [APK](https://github.com/Chistovik92/HydraVPN/releases/download/$TAG/HydraLite-full-$VERSION-armeabi-v7a.apk) |

**Какой у меня процессор.** Windows: «Параметры» → «Система» → «О системе», строка «Тип системы». Mac: меню Apple → «Об этом Mac» — «Чип Apple M…» значит Apple Silicon, «Процессор Intel» — Intel. Телефоны на Android почти все ARM64; приставки Android TV и старые телефоны — чаще ARM32 (\`armeabi-v7a\`).
**Windows 7 и 64-бит:** \`Hydra-desktop-$VERSION-windows-x64-classic.zip\` (Pro) или \`HydraLite-desktop-$VERSION-windows-x64-classic.zip\` (Lite) — Hydra Classic для Windows 7 SP1 x64.

¹ Hydra Classic — упрощённая оболочка на Swing для Windows 7, 32-битных систем и Raspberry Pi OS 32-бит: те же ядра и настройки, без раздела «Роутеры». В Windows-архиве Java внутри (запуск \`Hydra.vbs\` у Pro, \`HydraLite.vbs\` у Lite); на Linux нужна Java 11+ (\`./Hydra/hydra.sh\` у Pro, \`./HydraLite/hydra.sh\` у Lite). Windows XP не поддерживается — обходные пути в [docs/LEGACY.md](https://github.com/Chistovik92/HydraVPN/blob/master/docs/LEGACY.md).

\`Hydra-stub-$VERSION.apk\` и \`HydraLite-stub-$VERSION.apk\` — только для разработки: соединение в них симулируется.

### Как ставить
| Система | Что делать |
|---|---|
| Windows 10/11 | MSI или EXE — установка для текущего пользователя; ZIP — без установки, запустить \`Hydra.exe\`. SmartScreen может показать «Неизвестный издатель» → «Подробнее» → «Выполнить в любом случае» (установщик не подписан). Режим «Системный прокси» работает без прав администратора; для TUN Hydra предложит перезапуститься от администратора. |
| macOS 12+ | Открыть DMG, перетащить Hydra в «Программы». Приложение не нотаризовано: «Системные настройки → Конфиденциальность и безопасность → Всё равно открыть», либо \`xattr -dr com.apple.quarantine /Applications/Hydra.app\`. В режиме TUN macOS спрашивает пароль администратора. |
| Debian, Ubuntu, Mint | \`sudo apt install ./Hydra-desktop-…deb\` (Pro) или \`./HydraLite-desktop-…deb\` (Lite) |
| Fedora, RHEL, openSUSE | \`sudo dnf install ./Hydra-desktop-…rpm\` (Pro) или \`./HydraLite-desktop-…rpm\` (Lite) |
| Любой Linux | AppImage: \`chmod +x\` и запустить; tar.gz: \`Hydra/bin/Hydra\` (Pro) или \`HydraLite/bin/HydraLite\` (Lite). Системный прокси ставится в GNOME и KDE; для TUN система один раз спросит пароль (pkexec). |
| Android | Установить APK нужного издания и архитектуры (см. таблицы выше). Режим VPN система подтверждает сама. Hydra Pro обновляется поверх предыдущей версии; Hydra (Lite) ставится как отдельное приложение. |

**Протоколы на ПК:** VLESS (в т.ч. REALITY), VMess, Trojan, Shadowsocks, Hysteria2, TUIC, WireGuard, TrustTunnel, AmneziaWG (1.0–3.x); новые — AnyTLS, SSH, Snell, WDTT, Slipstream и протоколы форка hiddify-sing-box (Mieru, Psiphon, WARP и др.), в работе пока не проверялись; подписки; olcRTC и OpenFlux — BETA. SSTP и L2TP — пока только Android. В Hydra Classic для Windows 7 ядро — исходный sing-box 1.14.7: новых протоколов и AmneziaWG там нет.
EOF
fi

# Существующий опубликованный релиз никогда не изменяем. Перенести тег черновика
# можно только отдельным флагом; force-with-lease фиксирует ожидаемый remote object.
RELEASE_EXISTS=0
if "$GH" release view "$TAG" >/dev/null 2>&1; then
  RELEASE_EXISTS=1
  IS_DRAFT="$("$GH" release view "$TAG" --json isDraft --jq '.isDraft')"
  [[ "$IS_DRAFT" == "true" ]] || err "релиз $TAG уже опубликован — перевыпуск и замена assets запрещены"
fi

HEAD_COMMIT="$(git rev-parse HEAD)"
LOCAL_COMMIT="$(git rev-parse -q --verify "refs/tags/$TAG^{commit}" 2>/dev/null || true)"
REMOTE_REFS="$(git ls-remote --tags origin "refs/tags/$TAG" "refs/tags/$TAG^{}")"
REMOTE_OID="$(awk -v ref="refs/tags/$TAG" '$2 == ref { print $1; exit }' <<<"$REMOTE_REFS")"
REMOTE_COMMIT="$(awk -v ref="refs/tags/$TAG^{}" '$2 == ref { print $1; exit }' <<<"$REMOTE_REFS")"
[[ -n "$REMOTE_COMMIT" ]] || REMOTE_COMMIT="$REMOTE_OID"

if [[ -n "$REMOTE_COMMIT" && "$REMOTE_COMMIT" != "$HEAD_COMMIT" ]]; then
  [[ $REISSUE_DRAFT -eq 1 ]] || err \
"remote-тег $TAG указывает на $REMOTE_COMMIT, а HEAD — $HEAD_COMMIT.
       Для явного перевыпуска ЧЕРНОВИКА используйте --reissue-draft-tag после подтверждения владельца."
  [[ $RELEASE_EXISTS -eq 1 ]] || err "перенос существующего remote-тега без черновика $TAG запрещён"
  echo "    перевыпуск черновика: $TAG $REMOTE_COMMIT -> $HEAD_COMMIT"
  git tag -f -a "$TAG" -m "Hydra $VERSION" HEAD
  git push origin --force-with-lease="refs/tags/$TAG:$REMOTE_OID" "refs/tags/$TAG:refs/tags/$TAG"
elif [[ -z "$REMOTE_COMMIT" && -n "$LOCAL_COMMIT" && "$LOCAL_COMMIT" != "$HEAD_COMMIT" ]]; then
  [[ $REISSUE_DRAFT -eq 1 ]] || err \
"локальный тег $TAG указывает на $LOCAL_COMMIT, а HEAD — $HEAD_COMMIT.
       Для явного перевыпуска используйте --reissue-draft-tag после подтверждения владельца."
  git tag -f -a "$TAG" -m "Hydra $VERSION" HEAD
  git push origin "refs/tags/$TAG:refs/tags/$TAG"
else
  if [[ -z "$REMOTE_COMMIT" ]]; then
    if [[ -z "$LOCAL_COMMIT" ]]; then git tag -a "$TAG" -m "Hydra $VERSION" HEAD; fi
    git push origin "refs/tags/$TAG:refs/tags/$TAG"
  else
    echo "    remote-тег $TAG уже указывает на HEAD; используем его без переноса"
  fi
fi

if [[ $RELEASE_EXISTS -eq 1 ]]; then
  "$GH" release upload "$TAG" "${ALL_APKS[@]}" --clobber
else
  PRE=(); [[ "$VERSION" == *-* ]] && PRE=(--prerelease)   # 0.8.0-rc1 и т. п.: пре-релиз, не «последний»
  "$GH" release create "$TAG" "${ALL_APKS[@]}" --draft ${PRE[@]+"${PRE[@]}"} \
    --title "Hydra $VERSION" --notes-file "$NOTES_FILE"
fi
echo "    черновик $TAG с APK создан; остальные платформы собирает release.yml"

# --- 7. Ждём CI: публикация — только когда собраны и проверены ВСЕ платформы ----
if [[ $WAIT -eq 0 ]]; then
  step "Готово (без ожидания). Релиз опубликуется сам после release.yml: $("$GH" run list --workflow release.yml --limit 1 --json url --jq '.[0].url' 2>/dev/null || true)"
  exit 0
fi

step "Жду release.yml (desktop ×5, серверные бинарники, проверка состава)"
RUN_ID=""
for _ in $(seq 1 30); do
  RUN_ID="$("$GH" run list --workflow release.yml --branch "$TAG" --limit 1 --json databaseId --jq '.[0].databaseId' 2>/dev/null || true)"
  [[ -n "$RUN_ID" ]] && break
  sleep 10
done
[[ -n "$RUN_ID" ]] || err "release.yml для $TAG не запустился — проверьте Actions"
"$GH" run watch "$RUN_ID" --exit-status --interval 30 || err \
"release.yml упал — релиз $TAG остался черновиком. Логи: $("$GH" run view "$RUN_ID" --json url --jq .url)"

step "Готово: $("$GH" release view "$TAG" --json url --jq .url)"
