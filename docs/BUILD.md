# Сборка

## Требования

- Android Studio (Giraffe или новее) / Android Gradle Plugin 8.5+
- JDK 17
- Android SDK: `compileSdk 35`, `minSdk 26`
- Для нативных ядер: Go 1.27 (его требует форк hiddify-sing-box; `ios/Bridge/go.mod` — Go 1.27.1, этого требует SpoofDPI), `gomobile`, Android NDK; точные требования — в `scripts/build-*.sh`

## 1. Сборка без ядер (flavor `stub`)

Собирается сразу, без каких-либо `.aar`. Соединение симулируется (UI полностью
рабочий) — используйте для разработки интерфейса и в CI.

С 0.8.7 у Android два издания (`edition`): `pro` — **Hydra-Pro** (`ru.gidravpn.hydra`, с «Моими серверами» и панелями)
и `lite` — **Hydra** (`ru.gidravpn.hydralite`, только клиент). Имя задачи включает издание и движок: `proStub`,
`proNative`, `liteStub`, `liteNative`. «Нулевой» вариант для проверок — `proStub`.

```bash
gradle wrapper --gradle-version 8.9   # один раз, если нет gradlew.jar
./gradlew :app:assembleProStubDebug
# APK: app/build/outputs/apk/proStub/debug/app-pro-stub-debug.apk
./gradlew :app:assembleLiteStubDebug
# APK: app/build/outputs/apk/liteStub/debug/app-lite-stub-debug.apk
```

## 2. Сборка нативных ядер

### 2.1 sing-box → `libbox.aar`

**С 0.8.6 ядро — форк hiddify/hiddify-sing-box (ветка `v5`), а не исходный SagerNet/sing-box.** У форка тот же путь модуля
`github.com/sagernet/sing-box` (база 1.15.0-alpha.16, Go 1.27), поэтому он заменяет исходный один к одному и добавляет протоколы
и транспорты Hiddify (перечень и решения — `docs/versions/0.8.6.md`).

**`scripts/build-libbox.sh`:** клонирует форк на коммите из `desktop/build.gradle.kts` (`val hiddifyCommit`), инициализирует его
15 подмодулей (`replace/*`), ставит gomobile версии из `go.mod` форка (v0.1.12) и собирает `app/libs/libbox.aar` на четыре ABI.
Рядом пишутся метки `libbox.aar.version` (строка `hiddify-<краткий хеш>`, она же вшита в ядро) и `libbox.aar.patch`
(`UPSTREAM-FIXED`); `release.sh` без совпадающих меток и встроенной версии не выпустит APK. CI (`android.yml`) зовёт тот же скрипт.
Нужны Go 1.27 и Android NDK.

```bash
scripts/build-libbox.sh            # → app/libs/libbox.aar и метки
```

Теги сборки (одинаковы на всех платформах, кроме `with_gvisor`: на ПК туннель системный):

```
with_quic,with_wireguard,with_utls,with_clash_api,with_gvisor,
with_awg,with_masque,with_kcp,with_sudoku,with_bond,with_call,with_xdrive,with_naive_outbound,
badlinkname,tfogo_checklinkname0
```

> **Замечания по сборке (Windows, NDK 29.0.14206865):**
> - `-checklinkname=0` и теги `badlinkname,tfogo_checklinkname0` обязательны: иначе `link: invalid reference to os.checkPidfdOnce`;
> - `-androidapi 24` (у `:app` minSdk 26);
> - `-libname=box` и `-javapkg=io.nekohasekai` — как раньше;
> - в `PlatformInterface` у форка три новых метода: `systemCertificates()`, `usePlatformAutoRedirect()`, `createAutoRedirect(...)`
>   (`SingBoxCore.kt` на Android, `TunnelPlatformInterface.swift` на iOS).

**ПК:** готовых релизов у форка нет. `scripts/build-core.sh` собирает девять архивов
(`mirror/sing-box-hiddify-<хеш>-<цель>.{zip,tar.gz}`), `desktop/build.gradle.kts` закрепляет их SHA-256 и скачивает из релиза
`deps` репозитория (`scripts/mirror-deps.sh --publish`). Для Windows 7 в Classic остаётся исходный sing-box 1.14.7
(`val singBoxClassicVersion`): форку нужен Go 1.27, который на Windows 7 не работает, — новых протоколов Hiddify там нет.

**iOS:** `ios/Bridge/build.sh` собирает форк вместе с olcRTC и OpenFlux одной сборкой gomobile; замены форка перенесены
в `ios/Bridge/go.mod` (replace-директивы зависимости не наследуются).

Правка REALITY (SagerNet/sing-box#4520, `scripts/sing-box-reality-mlkem.patch`) больше не накладывается: фикс есть
в апстриме с 1.14.5 и в форке.

### 2.2 Xray-core → `libXray.aar`

**С 0.8.2-b — готовый AAR апстрима:** `scripts/fetch-libxray.sh` скачивает `libxray-android.zip` релиза XTLS/libXray
(SHA-256 закреплён), проверяет коммит Xray-core во всех четырёх ABI и кладёт `app/libs/libXray.aar`. Классы побайтно те же,
что у своей сборки, сегменты выровнены по 16 КБ, символы отладки вырезаны (58 МБ вместо 99). `scripts/release.sh` не выпустит
APK, если в `app/libs/libXray.aar` другой коммит Xray. Своя сборка ниже — запасной путь (например, нужен патч).

Официальный (единственный поддерживаемый апстримом) способ сборки — не голый
`gomobile bind`, а Python-скрипт репозитория:

```bash
git clone https://github.com/XTLS/libXray
cd libXray
git checkout v26.10.10  # метка = версия Xray-core внутри; на ПК закреплена та же (desktop/build.gradle.kts)
export ANDROID_HOME=<путь к Android SDK>
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/<версия>"   # см. `ls "$ANDROID_HOME/ndk"`
python3 build/main.py android
```
Нужны `git`, `go` (проект собран и проверен на Go 1.27), `python3`. Скрипт сам
ставит `gomobile`/`gobind` нужной версии (`prepare_gomobile()`), качает geo-данные
(`download_geo()`) и вызывает
`gomobile bind -target android -androidapi 21 -ldflags="-checklinkname=0 -extldflags=-Wl,-z,max-page-size=16384"`
(флаг `max-page-size=16384` — под 16 KB page size Android 15+). Результат —
`libXray.aar` в корне репозитория:
```bash
cp libXray.aar /path/to/Hydra/app/libs/
```

> **Windows и три нужных ABI.** Если `build/main.py` падает на `go mod tidy` («missing module declaration»),
> то же самое делает прямой вызов из корня libXray (подойдёт и на Linux/macOS) — собираются все четыре ABI релиза
> (arm64-v8a, armeabi-v7a, x86_64 и x86 — с 0.7.5 в релизе есть 32-битный Intel-APK; ~100 МБ):
> ```bash
> export ANDROID_HOME=… ANDROID_NDK_HOME="$ANDROID_HOME/ndk/<версия>"
> gomobile bind -target android/arm64,android/arm,android/amd64,android/386 -androidapi 21 \
>   -ldflags="-checklinkname=0 -extldflags=-Wl,-z,max-page-size=16384"
> ```
> Начиная с 0.7.3 `scripts/release.sh` не выпускает релиз без `libXray.aar` и без `assets/libxray.dex` внутри каждого
> full-APK: так Xray не пропадёт из сборки молча (в 0.6.x–0.7.2 переключатель «Xray Core» был неактивен).

> Xray-core сам tun не обслуживает — но **отдельный tun2socks-мост
> (hev-socks5-tunnel) не нужен**: Xray поднимается headless с локальным
> socks5-inbound (`127.0.0.1:10808`, см. `XrayConfigBuilder`), а роль моста
> берёт на себя уже проверенный на устройстве sing-box —
> `SingBoxConfigBuilder.buildXrayBridge()` строит tun-конфиг с единственным
> `socks`-outbound на этот же порт. Подробности — [PROTOCOLS.md](PROTOCOLS.md),
> раздел «Xray».

**Реальный API (сверено декомпиляцией собранного `.aar`, не догадкой)**:
библиотека НЕ экспортирует отдельные `runXray()`/`stopXray()` — единственная
точка входа `LibXray.invoke(requestJson): String`, где `requestJson` —
`{"apiVersion":3,"method":"runXray","payload":{"xrayJson":"..."}}`, ответ —
`{"success":bool,"data":..,"error":".."}`. Поддерживаемые `method`:
`getFreePorts, convertShareLinksToXrayJson, convertXrayJsonToShareLinks,
generateAgeKeyPair, countGeoData, pingBatch, testXray, runXray, stopXray,
xrayVersion, getXrayState`. Для protect() сокетов — `LibXray.registerDialerController(...)`
с интерфейсом `DialerController { protectFd(fd: Long): Boolean }`
(параметр — `long`, не `int`). Java-пакет сгенерированных классов — `libXray`
(`libXray.LibXray`, `libXray.DialerController`), сверено `javap` по факту сборки.

> **Критично: `libXray.aar` работает в ОТДЕЛЬНОМ процессе И грузится
> изолированным `DexClassLoader` — не как обычная Gradle-зависимость.**
> Оба — независимые `gomobile bind`-сборки (`libbox.aar`/`libXray.aar`),
> каждая тащит свою копию generic-обвязки gobind (`go.Seq`/`go.Universe`/
> `go.error`, пакет `golang.org/x/mobile/bind/java`) — апстрим (README
> `XTLS/libXray`) прямо предупреждает: Go не поддерживает два независимо
> собранных рантайма в одном процессе.
>
> На практике этот путь прошёл через пять живых багов подряд (см.
> docs/HANDOFF.md, «Честные оговорки», за полным разбором) — коротко:
> - Оставить одну копию `go.*` (дедуп) собирается, но в рантайме грузит
>   НЕ ТУ `.so` — `go.Seq.<clinit>` зашивает имя библиотеки на этапе сборки
>   (`System.loadLibrary("box")` у libbox vs `"gojni"` у libXray), копии
>   не взаимозаменяемы.
> - Переименовать пакет (`go`→`xraygo`, через ASM) тоже не работает — у
>   gomobile implicit JNI-linking, `.so` экспортирует символы вида
>   `Java_go_Seq_init` по ИСХОДНОМУ имени класса; переименование ломает
>   связь, а не чинит её.
> - Обычный `DexClassLoader` с parent = classloader процесса тоже не
>   спасает — родитель всё равно РЕЗОЛВИТ `go.Seq` от libbox (та же
>   проблема, но через делегацию классов, а не merge дексов).
>
> Итоговая рабочая схема — два независимых шага:
> 1. **Процесс.** `XrayEngineService` (`app/src/nativeXrayReal/.../vpn/core/xray/`)
>    объявлен в `AndroidManifest.xml` с `android:process=":xray"` — реальный
>    Go-рантайм Xray живёт в отдельном ОС-процессе, полностью изолированном от
>    основного процесса (там же — sing-box/`libbox.so`). Общение — AIDL
>    (`IXrayEngine`/`IXraySocketProtector`, `app/src/main/aidl/`), через
>    границу летают только `String`/`ParcelFileDescriptor`, без Go-типов.
>    `protect()` сокетов идёт в обратную сторону (`:xray` → главный процесс,
>    где живёт `VpnService`) тем же путём: `ParcelFileDescriptor.fromFd()` —
>    Binder дублирует fd на уровне ядра при передаче, поэтому закрытие локальной
>    копии после вызова не трогает исходный fd (Xray продолжает им пользоваться).
> 2. **Изоляция классов.** Даже отдельный процесс не спасает, пока классы
>    Xray попадают в ОБЩИЙ дех приложения (та же проблема — что дедуп, что
>    переименование). Поэтому `libXray.aar` НЕ подключён как обычная
>    Gradle-зависимость вовсе: `app/build.gradle.kts` двумя задачами
>    (`extractLibXrayNativeLibs`/`libXrayToDex`) вынимает из него `.so`
>    (в обычные `jniLibs`, как всегда) и НЕТРОНУТЫЙ `classes.jar` пересобирает
>    через `d8` в отдельный `classes.dex`-ассет. В рантайме `XrayEngineService`
>    грузит его через `DexClassLoader` с **`parent = null`** (только
>    boot-classloader — до classpath приложения, где сидит libbox'овский
>    `go.Seq`, достать неоткуда) и работает с классами через reflection
>    (`Class.forName`/`Method.invoke`/`Proxy` для `DialerController`).
>    ART при этом требует, чтобы dex-файл был **read-only** для самого
>    процесса (`dexFile.setReadOnly()`) — иначе `DexClassLoader` откажет с
>    `Writable dex file ... is not allowed`. Всё автоматически, руками
>    ничего делать не нужно — просто положите `libXray.aar` в `app/libs/`.

**Подтверждено на реальном устройстве** (OnePlus CPH2747, 2026-09): VLESS
через Xray Core поднимается и передаёт трафик. `libXray.aar` собран
официальным скриптом (Go 1.27.0), `:app:assembleNativeDebug`/`assembleNativeRelease`
с обоими `.aar` — `BUILD SUCCESSFUL`. Дополнительно по пути нашлись и
починены: `fdsan`-краш в `HydraVpnService` (двойное закрытие tun-fd при
ранней ошибке `XrayCore.start()`) и `geoip:private` в маршрутизации без
файла `geoip.dat` (заменено на явные CIDR приватных диапазонов,
`XrayConfigBuilder.PRIVATE_IP_RANGES`) — см. docs/HANDOFF.md, «Честные
оговорки», за полным разбором.

### 2.3 AmneziaWG → `libwg-go.so`

**Не gomobile.** Официальный `amnezia-vpn/amneziawg-android` собирает `amneziawg-go` как
обычную C-shared библиотеку (`tunnel/tools/libwg-go`) с готовым JNI-слоем. Она не тащит
свою копию `go.Seq` и потому не конфликтует с libbox/libXray (см. комментарий про
«две gomobile-сборки» в `app/build.gradle.kts`).

```bash
scripts/build-awg.sh            # Hydra-Pro: app/libs/awg/<abi>/libwg-go.so
EDITION=lite scripts/build-awg.sh   # Hydra: app/libs/awg-lite/<abi>/libwg-go.so  (0.8.7)
```

Скрипт клонирует апстрим (без submodule'ей — `wg`-утилиты нам не нужны) и собирает четыре
ABI. Что важно знать:

- Имя JNI-класса жёстко зашито в библиотеку: `org.amnezia.awg.GoBackend`
  (`app/src/native/java/org/amnezia/awg/GoBackend.kt`) — не переименовывать.
- В апстриме Go — патченый 1.24.2 (`goruntime-boottime-over-monotonic.diff`, время
  на suspend); мы собираем обычным Go из PATH без патча — на устройстве это не проверялось.
- **Путь UAPI-сокета зашит флагом линковки под пакет приложения** (`/data/data/<пакет>/cache/amneziawg`).
  `awgTurnOn` обязан создать в нём сокет, поэтому `.so` от чужого пакета собирается, но туннель не поднимается
  (`EACCES`). Отсюда два каталога — по одному на издание; скрипт и `scripts/release.sh` сверяют пакет в бинарнике.
- `HydraVpnService.establishTun` для AWG берёт адрес/DNS/MTU/маршруты из конфига (WireGuard
  не делает NAT — заглушка 172.19.0.1 не годится).

### 2.4 WDTT → `libwdtt.so` (beta, 0.8.6)

Клиент — `go_client` из SpaceNeuroX/proxy-turn-vk-android (GPL-3.0, метка v1.5.0, коммит закреплён)
с патчем `scripts/wdtt-hydra.patch`: в сборке Hydra остаётся только авторизация через VK Teams
(без аккаунта VK и без капчи); режимы «Ссылки VK»/«Аккаунт VK», автоматический решатель капчи
и ротация браузерных профилей удалены. Это обычный Go-**исполняемый файл**: приложение запускает
его подпроцессом из `nativeLibraryDir` в режиме `-mode socks` (SOCKS5 на `127.0.0.1:10812`), а sing-box
ведёт tun — та же схема, что у OpenFlux. Для ПК тот же клиент собирает `desktop/build.gradle.kts`
(`downloadWdtt`, без cgo). Детали и лицензии — docs/ECOSYSTEM.md, THIRD_PARTY_NOTICES.md.

```bash
scripts/build-wdtt.sh       # → app/libs/wdtt/<abi>/libwdtt.so (arm64-v8a, armeabi-v7a, x86_64, x86)
```

- Нужны Go ≥ 1.26 и Android NDK: без cgo клиент под Android не линкуется.
- Нужен флаг `-checklinkname=0` (зависимость `wlynxg/anet`), он есть в скрипте.
- Файл ≈ 17–19 МБ на ABI.
- Сервер — на стороне пользователя (`wdtt-server`); ссылки импортируются как обычные
  (`wdtt://…`, `qwdtt://config?…`, JSON-профиль), в т.ч. по QR.

### 2.5 olcRTC → `libolcrtc.so` (beta)

Апстрим `openlibrecommunity/olcrtc` (WTFPL; **архивирован 14.09.2026**, см. docs/ECOSYSTEM.md). Клиент (`cmd/olcrtc`, режим `cnc`) — обычный
Go-**исполняемый файл**, поднимающий локальный SOCKS5; приложение запускает его подпроцессом
из `nativeLibraryDir` (поэтому файл называется `libolcrtc.so`) и подключает sing-box как
мост к tun (`buildXrayBridge`) — тот же приём, что у Xray.

```bash
scripts/build-olcrtc.sh       # → app/libs/olcrtc/<abi>/libolcrtc.so
```

- Нужен флаг `-checklinkname=0` (зависимость `wlynxg/anet`), он есть в скрипте.
- Файл ≈ 33 МБ на ABI — full-APK заметно вырос.
- Сервер (`olcrtc srv`) и ключ (64 hex) — на стороне пользователя; ссылка формата
  `olcrtc://<провайдер>?<транспорт>@<комната>#<ключ>$<комментарий>` (docs/uri.md апстрима)
  импортируется как обычная (в т.ч. по QR).

### 2.5а OpenFlux → `libopenflux.so` (beta)

Апстрим `p1neappleXpress/OpenFlux` (GPL-3.0). Исполняемый клиент (`--role client --inbound socks5`),
запускается подпроцессом, как в официальном OpenFluxAndroid; CGO обязателен (иначе нет DNS на Android).

```bash
scripts/build-openflux.sh     # → app/libs/openflux/<abi>/libopenflux.so (около 14 МБ на ABI)
```

### 2.5б ByeDPI → `libciadpi.so` (0.7.13)

Апстрим `hufrea/byedpi` (MIT, v0.17.3). `ciadpi` — Си-программа с локальным SOCKS5; запускается подпроцессом из `nativeLibraryDir`, как OpenFlux.

```bash
scripts/build-byedpi.sh       # → app/libs/byedpi/<abi>/libciadpi.so (NDK, 4 ABI)
```

- **ПК:** готовые бинари релиза (Windows x64, Linux x64/arm64 и их Classic-варианты) скачивает Gradle-задача `downloadByeDpi` с проверкой SHA-256
  (`desktop/build.gradle.kts`); для macOS бинарей нет — собирается из исходников метки.
- **iOS:** подпроцессы запрещены, поэтому исходники ByeDPI собраны статической библиотекой `ios/Packages/CiaDPI` (SwiftPM) и крутятся потоком внутри расширения.
- **Telegram по WebSocket** своей сборки не требует: это обычный Kotlin-код `shared/.../data/tgws`; Android берёт его из модуля `:shared` напрямую,
  на ПК — так же через `:shared`. Задач-копий в `app/` нет.
- **Перед каждым релизом:** `scripts/check-updates.sh`; пересобирать `build-openflux.sh` и `build-olcrtc.sh` (устаревший клиент уже уходил в релиз 0.7.8–0.7.9).

### 2.5в TrustTunnel → `libtrusttunnel.so`

Апстрим `TrustTunnel/TrustTunnelClient` (Apache-2.0), закреплённый тег задаёт `TRUSTTUNNEL_REF` (по умолчанию
`v1.3.0`). Нужны Python 3.13+, CMake 3.24+, Conan 2.12.x, Go, Ninja, Rust 1.95 с четырьмя
Android targets + cargo-ndk и Android NDK **29.0.14206865**; полный список — в начале
`scripts/build-trusttunnel.sh`. Скрипт создаёт venv внутри временного чекаута, закрепляет Conan 2.12.x
(версия upstream CI) и не требует глобальной установки Conan. Для Git-зависимостей Rust он по умолчанию включает
`CARGO_NET_GIT_FETCH_WITH_CLI=true`: на Windows это позволяет Cargo использовать системные proxy Git. Для host-side
Rust build scripts на Windows нужен рабочий MSVC linker + Windows SDK либо toolchain `1.95-x86_64-pc-windows-gnu`
с теми же четырьмя Android targets (выбирается через `RUSTUP_TOOLCHAIN`).

```bash
scripts/build-trusttunnel.sh  # → app/libs/trusttunnel/<abi>/libtrusttunnel.so, 4 ABI
```

Это исполняемый клиент `trusttunnel_client`, запускаемый подпроцессом из `nativeLibraryDir` (имя `lib*.so` нужно,
чтобы Android распаковал файл). Скрипт собирает exact target `trusttunnel_client`, а не JNI `trusttunnel_android`,
удаляет ненужные для runtime символы через NDK `llvm-strip --strip-unneeded` и проверяет ELF class/machine, PIE и
`PT_INTERP`: shared library с именем `libtrusttunnel.so` не принимается.
Для релиза обязательны arm64-v8a, armeabi-v7a, x86_64 и x86: отсутствие любого ABI
останавливает `release.sh`, а CI повторно проверяет файлы уже внутри каждого full-APK.

### 2.5г SpoofDPI → `libspoofdpi.so` (0.8.6)

Второй движок обхода DPI рядом с ByeDPI. Апстрим `xvzc/spoofdpi` (Apache-2.0), метка v1.7.0 (`ff973f89`), закреплена в
`spoofDpiCommit` (`desktop/build.gradle.kts`) и `SPOOFDPI_REF` (`scripts/build-spoofdpi.sh`). Готовых бинарей апстрим не
выпускает — везде сборка из исходников. Это исполняемый файл Go, как olcRTC: запускается подпроцессом и слушает SOCKS5.

```bash
scripts/build-spoofdpi.sh     # → app/libs/spoofdpi/<abi>/libspoofdpi.so (Go + NDK, 4 ABI)
```

- **ПК (включая Classic):** задачи `downloadSpoofDpi` и `classicPrepare*` собирают его из того же коммита без cgo — нужен
  только `go` и git. Без `go` движок в пакет не попадает, и `scripts/package-desktop.sh` останавливает сборку.
- **`scripts/spoofdpi-hydra.patch`** (15 файлов, 789 строк): один патч для всех платформ, накладывается на чистую метку v1.7.0.
  Первое — сборка без cgo: работа с сокетами написана через unix-константы, а захват пакетов (нужен только поддельным пакетам)
  под macOS и Windows ARM64 требует libpcap; патч разносит первое по файлам ОС, а второе там заменяет ошибкой при открытии.
  Для Android патч ничего не меняет. Второе — вход внутрь процесса для iOS: пакет `inprocess` и
  `serve.RunEmbedded(ctx, args, logOut, onListen)` — тот же сервер с теми же аргументами, но без сигналов, TUI и настройки
  сети; `onListen` вызывается один раз, когда сервер начал слушать.
- **Патчи всегда с LF** (`*.patch eol=lf` в `.gitattributes`): `git apply` не применяет патч с CRLF к дереву с LF
  (проверено на Git 2.56), а патч с LF — к любому дереву.
- **iOS:** подпроцессов на iOS нет, поэтому движок работает внутри расширения. Он входит в ту же сборку gomobile, что и ядро
  (`ios/Bridge/build.sh`, пакет `hydraspoof`; в Swift — `SpoofDpiRunner.swift`, вызывает `HydraspoofStart/Stop/IsRunning`). Готовность
  сообщает сам сервер — когда его прослушиватель создан. Клон SpoofDPI с патчем
  скрипт готовит сам (`third_party/spoofdpi`, `replace` в `ios/Bridge/go.mod`); модулю нужен Go 1.27.1 — так требует
  `go.mod` самого SpoofDPI. На Windows 7 (Classic) движка нет — там недоступны Go-клиенты.

### 2.5д Пакетные движки zapret2 и zapret на ПК (0.8.6, только Windows)

Оба — готовые бинари, ничего не собирается. В стабильном 0.8.6 они выбираются в списке «Движок» вкладки «Маршруты» → «Обход DPI»
(в пре-релизах 0.8.6-a и 0.8.6-a2 у zapret2 была отдельная вкладка).

- zapret2 (`winws2`, bol-van/zapret2 v1.0.9, MIT): задача `downloadZapret2` (`desktop/build.gradle.kts`) скачивает архив релиза
  (SHA-256 закреплён в `zapret2Sha`; апстрим, затем зеркало `deps` — `scripts/mirror-deps.sh`), проверяет хеш и раскладывает
  в `<os>-<arch>/zapret2/` бинари своей архитектуры (`binaries/windows-x86_64` или `windows-x86`), `lua/`, `files/fake/` и лицензию.
- zapret (`winws`, bol-van/zapret v72.13, MIT): задача `downloadZapret`, архив `zapret-v72.13.zip` (`zapretSha`), раскладка
  `<os>-<arch>/zapret/` — `winws.exe`, `cygwin1.dll`, `WinDivert.dll` + `.sys`, `files/fake/`, лицензия. `WinDivert` и
  `cygwin1.dll` те же, что у zapret2 (побайтово), поэтому тексты лицензий общие (`desktop/packaging/licenses`).
- Для macOS, Linux и Windows ARM64 задачи ничего не делают (ARM64 в релизе нет). Classic берёт те же архивы в
  `Hydra/resources/zapret2/` и `Hydra/resources/zapret/`. Состав пакета проверяют `scripts/package-desktop.sh`,
  `scripts/check-release-assets.sh` и `desktop.yml`.

### 2.6 Сборка приложения с ядрами (flavor `native`)

```bash
./gradlew :app:assembleProNativeDebug     # Hydra-Pro
./gradlew :app:assembleLiteNativeDebug    # Hydra (клиент без панелей)
```

AmneziaWG подключается из своего каталога на издание: `app/libs/awg/` для Pro и `app/libs/awg-lite/` для Lite
(`EDITION=lite scripts/build-awg.sh`, см. 2.3). Если каталога нет, сборка проходит с предупреждением, а AmneziaWG
и WireGuard в этом APK не подключатся — жёстко это проверяет только `scripts/release.sh`.

При обновлении `.aar` компилятор может указать на несоответствие сигнатур
`PlatformInterface` — доопределите недостающие методы под новую версию libbox
(референс: `io.nekohasekai.sfa.bg.PlatformInterfaceWrapper` в SFA).

## 3. Выпуск релиза

Только через скрипт — он не даст выпустить нерабочий релиз:

```bash
scripts/release.sh --dry-run   # собрать и проверить, ничего не публикуя
scripts/release.sh             # собрать, проверить и опубликовать
```

Что делает скрипт:

1. читает версию из `app/build.gradle.kts` и ожидаемую версию sing-box из `desktop/build.gradle.kts`;
2. проверяет `libbox.aar.version`, метку REALITY-патча и встроенную версию внутри `libbox.aar`, а также Xray,
   AmneziaWG и обязательные executable `libtrusttunnel.so` всех ABI (ELF class/machine, PIE/`PT_INTERP`, без `SONAME`);
3. собирает **stub** и **native** (четыре full-APK по ABI);
4. проверяет в каждом full-APK sing-box, Xray, ByeDPI, OpenFlux, olcRTC, AmneziaWG и TrustTunnel именно для его ABI,
   включая повторный ELF gate извлечённого TrustTunnel;
5. проверяет, что артефакты не перепутаны (в stub нет ядра), размер full-APK правдоподобен, а подпись не Android Debug;
6. ставит тег `vX.Y.Z` и создаёт черновик с Android APK; `release.yml` достраивает остальные платформы, повторно
   проверяет все ассеты/native payload и только после этого публикует релиз.

> **Почему так.** Релиз 0.6.0 сначала уехал с одной stub-сборкой, в которой
> соединение симулируется, — то есть с неработающим приложением. Разбор — в
> `docs/HANDOFF.md`, «Честные оговорки». Кроме скрипта есть ещё две страховки:
> Gradle-проверка (`checkNativeCores`) и CI-страж
> (`.github/workflows/release-guard.yml`), который валит проверку, если у
> опубликованного релиза нет full-APK или внутри него нет ядра.

**Никогда не публикуйте релиз только со stub-APK** — это сборка для разработки
интерфейса и CI, туннель в ней не поднимается.

## 4. Подпись релиза

Подключение к Gradle **уже сделано** (`app/build.gradle.kts`): если в корне
проекта лежит `keystore.properties`, release-сборка подписывается им; если файла
нет — собирается как раньше, чтобы сборка не ломалась у того, у кого ключа нет.

От вас нужен только сам ключ — он намеренно не хранится в репозитории и не
создаётся автоматически:

```bash
keytool -genkey -v -keystore Hydra.jks -alias Hydra \
  -keyalg RSA -keysize 4096 -validity 10000
```

```properties
# keystore.properties (в .gitignore, рядом с settings.gradle.kts)
storeFile=Hydra.jks
storePassword=...
keyAlias=Hydra
keyPassword=...
```

> Потеряете ключ — обновления уже установленного приложения станут невозможны
> (Android не примет APK с другой подписью). Храните `.jks` и пароли вне репозитория.

### Ключ Hydra (Lite)

С 0.8.7 у изданий Android **свои ключи**: Hydra-Pro (`ru.gidravpn.hydra`) подписывается
ключом 0.8.6 (четыре свойства без префикса) — иначе обновление установленного приложения
станет невозможным. Hydra (`ru.gidravpn.hydralite`) подписывается собственным ключом —
те же четыре свойства с префиксом `lite.`:

```properties
lite.storeFile=HydraLite.jks
lite.storePassword=...
lite.keyAlias=Hydra
lite.keyPassword=...
```

Ключ создаётся той же командой `keytool -genkey` (RSA 4096, 10000 дней), отдельным
keystore. Без свойств `lite.*` Lite подписывается ключом Pro, как до разделения.
`scripts/release.sh` сверяет сертификат каждого APK с его keystore и отменяет публикацию,
если издание подписано чужим ключом.

## 5. ABI

Ядра собираются под `arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86` (см. `splits.abi`). 32-битные системы ПК и Windows 7 — Hydra Classic, см. [LEGACY.md](LEGACY.md).
`.aar` от gomobile обычно содержит нужные ABI; при рассинхроне уменьшите список.
