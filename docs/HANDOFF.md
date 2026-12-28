# HANDOFF — состояние проекта Hydra

Документ для продолжения работы (в т.ч. под другим аккаунтом/у другого
разработчика). Главные источники контекста: `CHANGELOG.md` (детальный лог
по версиям 0.1.0 → 0.8.6) и `docs/PROTOCOLS.md`.

## Что это

**Hydra** — мультипротокольный VPN-клиент для Android, ПК (Windows, Linux, macOS) и iOS.
- Пакет / appId: `ru.gidravpn.hydra`
- Стек: Kotlin + Jetpack Compose, minSdk 26, compileSdk 35
- Лицензия: **GPL-3.0** (`LICENSE`), сторонние компоненты — `THIRD_PARTY_NOTICES.md`
- Сайт: https://gidravpn.ru · Telegram: https://t.me/+WWJFBZVhxBs4ZmNi
- Последний стабильный выпуск: **0.8.6** (26.12.2026, versionCode 99, тег `v0.8.6` → `6e50b03` — он же был `master` в момент выпуска; выпущен из `master` полным конвейером, 33 ассета, «Latest»): Hiddify-Manager — протоколы и транспорты форка hiddify-sing-box, установка панели, ноды и копии; все обходы DPI в одном месте (ByeDPI, SpoofDPI, zapret, zapret2); мастер подбора по правилам blockcheck; сервер WDTT и панель WDTT; Slipstream (ПК, Linux); профиль домена сервера; ECH и Naive. Что проверено вживую и что нет — `CHANGELOG` `[0.8.6]` и [`docs/versions/0.8.6.md`](versions/0.8.6.md), раздел «0.8.6: стабильный выпуск». `master` сейчас на `88b3d2a` — после тега в него добавлены только строка истории, исправление `scripts/build-libbox.sh` и выверка документации под 0.8.6; код 0.8.7 — в ветке `claude/0-8-7`. Прежний стабильный — **0.8.5** (05.12.2026, versionCode 95, тег `v0.8.5` → `e77dca3`, на `master`): объём rc1 плюс исправления по логам и скриншотам владельца и TG WS через Cloudflare — что проверено и что нет, в [`docs/versions/0.8.5.md`](versions/0.8.5.md). Ещё раньше — **0.8.4** (28.11.2026, versionCode 90, тег `v0.8.4`). Пре-релизы 0.8.6: **0.8.6-a** (versionCode 96, тег `v0.8.6-a` → `b3f3ef9`, опубликована 13.12.2026, 29 ассетов), **0.8.6-a2** (versionCode 97, тег `v0.8.6-a2` → `218a484`, опубликована 17.12.2026), **0.8.6-b** (versionCode 98, тег `v0.8.6-b` → `121796b`, опубликована 18.12.2026, 33 ассета); `0.8.6-b2` отдельным релизом не выходила — вошла в 0.8.6. Пре-релизы 0.8.5: **0.8.5-a** (versionCode 91) — 29.11.2026 as-is с частичным набором assets; **0.8.5-b** (versionCode 92, тег `v0.8.5-b` → `fe1a597`) — 30.11.2026 вручную as-is: 21 ассет, без Linux x64 и Classic (резолв KSP, issue #58). **0.8.5-b2** (versionCode 93, тег `v0.8.5-b2` → `52e3847`) — 02.12.2026 полным конвейером: 29 ассетов, все платформы (issue #58 исправлен коммитом `9d8fefd`, закрыт 05.12.2026). **0.8.5-rc1** (versionCode 94, тег `v0.8.5-rc1` → `076aec5`) — 05.12.2026: 29 ассетов, все платформы (аудит устойчивости и исправления перед выпуском); честные ограничения — [`docs/versions/0.8.5.md`](versions/0.8.5.md).
- Флейворы сборки: `stub` (симуляция, без нативных `.aar`, собирается и в CI) и
  `native` (реальные ядра, требует `.aar`/`.so`).

## Быстрый старт

```bash
# stub-сборка (симуляция соединения — для UI/логики/CI); издание + движок: proStub / liteStub / proNative / liteNative
./gradlew :app:assembleProStubDebug
# full-сборка (реальный туннель) — нужен app/libs/libbox.aar, см. docs/BUILD.md:
./gradlew :app:assembleProNativeDebug
```
`gradle-wrapper.jar` в репозиторий не кладётся (бинарник) — CI генерирует его
сам (`.github/workflows/android.yml`), локально: `gradle wrapper`.

**Перед тем как решить, что native-сборка невозможна — посмотрите `ls app/libs/`.**
`.aar` не в git, но локально обычно лежит; `assembleProNativeDebug` собирается
за ~20 с. Почему это предупреждение здесь — см. «Честные оговорки» (0.6.0).

## 0.8.7 в работе

План [`docs/versions/0.8.7.md`](versions/0.8.7.md) — ZOLA-OS / MARVEL, разделение на **Hydra-Pro** (`ru.gidravpn.hydra`, с «Моими серверами» и установкой панелей, включая AdGuard Home) и бесплатный **Hydra** (`ru.gidravpn.hydralite`, без панелей), встроенная AdGuard-фильтрация DNS в обеих версиях; оба приложения бесплатны, монетизация — только подписки и сопровождение через бота «Радар».

## Защита от пустых релизов

Релиз без рабочего full-APK (то есть с одной stub-сборкой, где соединение
симулируется) — это неработающее приложение у пользователя. Поставлены три
независимые страховки:

1. **`scripts/release.sh`** — единственный правильный способ выпуска. Собирает
   обе сборки и **проверяет, что внутри full-APK реально есть `lib/*/libbox.so`**;
   без этого до публикации не доходит. Есть `--dry-run`.
2. **Gradle-задача `checkNativeCores`** — при сборке flavor `native` без
   `libbox.aar` даёт внятное объяснение вместо невнятной ошибки резолва
   зависимости (именно её легко принять за «native собрать нельзя»).
3. **CI-страж `.github/workflows/release-guard.yml`** — срабатывает на
   публикацию/редактирование релиза, скачивает full-APK и валит проверку, если
   его нет или внутри нет ядра. Ловит релизы, сделанные в обход скрипта.

## Статус по сервисам (полностью — в `docs/SERVICES.md`)

| Сервис | Движок | Статус |
|---|---|---|
| VLESS/VMess/Trojan/SS/Hysteria2/TUIC/WireGuard и протоколы Hiddify (AnyTLS, SSH, Snell, Mieru, Naive, ECH, WARP и др.) | hiddify-sing-box `8bbc71e` / Xray 26.11.9 | `libbox.aar`, `Libbox.xcframework`, бинарь ПК; нативные .aar/.so в `app/libs/` (см. `docs/BUILD.md`) |
| AmneziaWG 1.0/1.5/2.0/3.x | amneziawg-go 3.1.20261116 | `libwg-go.so`; генерация `.conf`/uapi готова |
| Xray (альт. ядро) | Xray-core | `libXray.aar` (отдельный процесс `:xray`, мост — sing-box); с 0.7.3 встроен в каждый релизный full-APK, не BETA |
| **SSTP** | userspace PPP/TLS | **готово на Kotlin** (LCP/PAP/MS-CHAPv2/IPCP + crypto-binding); нужен on-device тест |
| **L2TP** | userspace PPP/UDP | **готово на Kotlin** (без IPsec/ESP); нужен on-device тест |
| PPTP | userspace PPP + GRE | **0.7.19:** Android через root-помощника (raw GRE), Windows через RAS; не проверено на сервере |
| **WDTT** (beta, 0.8.6) | подпроцесс `libwdtt.so` + SOCKS5 → sing-box | WG через TURN ВК, только режим VK Teams (без аккаунта и капчи); нужен свой `wdtt-server`; Android и ПК — подпроцесс, iOS — клиент внутри расширения (мост `hydrawdtt`) |
| **olcRTC** (beta) | подпроцесс `libolcrtc.so` + SOCKS5 → sing-box | TCP-over-WebRTC; Android, ПК, iOS (0.7.10); апстрим заархивирован |
| **OpenFlux** (beta) | подпроцесс `libopenflux.so` + SOCKS5 → sing-box | клиент v0.17.1, `openflux://v1/`; Android, ПК, iOS |
| **Обход DPI** (0.8.6: все движки в одном месте) | ByeDPI (`ciadpi` v0.17.3), SpoofDPI 1.7.0 (локальный SOCKS5 :10880); zapret v72.13 и zapret2 1.0.9 (пакетный перехват WinDivert, ПК Windows 10+) | «Маршруты» → «Обход DPI»: список «Движок» и стратегии; мастер подбора по правилам blockcheck (Android, ПК, iOS) |
| **Telegram по WebSocket** (0.7.14; аудит 0.8.5-a) | собственный tg-ws-proxy, MTProto :10870 и SOCKS5 :10881, независимые loopback-listeners | Android, ПК и iOS; preset без listener не считается запущенным прокси; подробно — `docs/ROUTING.md` |
| **Geo-базы** (0.7.13) | `.srs` sing-box, загрузка в приложении | источники, зеркала, откат; все платформы |

Ознакомительные/экспериментальные (WDTT, olcRTC) помечены в UI плашкой **BETA-доступ**
(`Protocol.beta = true`, компонент `BetaBadge`).

## Дорожная карта

Вынесена в [`docs/ROADMAP.md`](ROADMAP.md) (19.09.2026, упорядочена 08.10.2026): план 0.7.11 (OpenFlux как в официальных клиентах, TestFlight, скорость, идеи Meridian — `docs/versions/0.7.11.md`), 0.7.13 (обход DPI, полная маршрутизация как на роутерах и geo-базы динамическим слоем — `docs/versions/0.7.13.md`; номер 0.7.12 пропущен по решению владельца), 0.8.0 → 0.8.4, выпущенные этапы по порядку, фазы 8–13 и дословная история фаз 0–7. Хронология всех версий с коммитами и журнал идей — [`docs/HISTORY.md`](HISTORY.md). Открытые технические задачи — ниже, в «Открытых задачах (TODO)».

## Открытые задачи (TODO)

1. ✅ **Нативные ядра** (`docs/BUILD.md`) — все собраны и входят в каждый релизный full-APK (pins 0.8.6):
   `libbox.aar` (hiddify-sing-box `8bbc71e`), `libXray.aar` (Xray 26.11.9, `scripts/fetch-libxray.sh`),
   AmneziaWG (`libwg-go.so`, v3.1.20261116), `libolcrtc.so`, `libopenflux.so` (0.17.1), `libciadpi.so` (0.17.3),
   `libspoofdpi.so` (1.7.0), `libwdtt.so` (1.5.0), `libtrusttunnel.so` (1.3.0).
   Сборка — `scripts/build-*.sh` (результаты в `app/libs/`, в git не входят); сверка версий — `scripts/check-updates.sh` перед каждым релизом;
   Перед `release.sh` пересобирать OpenFlux, olcRTC и WDTT (устаревший клиент уже уходил в релиз).
2. **On-device проверка SSTP/L2TP**: согласование PPP, MS-CHAPv2, IPCP, SNAT/чек-суммы
   в `TunBridge`, SSTP crypto-binding против реального SoftEther/Mikrotik.
3. ~~sing-box PlatformInterface: доопределить версионно-зависимые методы~~ —
   готово в 0.5.3: `getInterfaces`/`startDefaultInterfaceMonitor`/`systemCertificates`
   проверены живым подключением на реальном устройстве (см. CHANGELOG 0.5.3).
   `readWIFIState` осознанно `null` (policy-based routing не используется).
4. ~~Xray~~ — **сделано и подтверждено живьём (0.6.6/0.6.7); с 0.7.3 — штатное ядро, не BETA**.
   `libXray.aar` собран (Go 1.27, официальный `python3 build/main.py android`).
   Xray-core в отдельном процессе (`:xray`, `XrayEngineService`) — классы
   грузятся ИЗОЛИРОВАННЫМ `DexClassLoader` (`parent = null`, свой
   `classes.dex` собран из нетронутого `classes.jar` через `d8`,
   `.so` — обычные `jniLibs`), а не как обычная Gradle-зависимость: libbox
   и libXray несут несовместимую обвязку gobind (`go.Seq` и т.п. — у каждой
   свой `System.loadLibrary`, JNI-символы жёстко привязаны к исходному имени
   класса), ни дедуп, ни переименование пакета не работают — подробный разбор
   всех пяти багов по пути (два Go-рантайма, неверная `.so`, JNI-символы,
   read-only dex, parent-делегация classloader'а, `fdsan`-краш в
   `HydraVpnService`, `geoip:private` без `geoip.dat`) — «Честные оговорки»
   ниже. Xray поднимается headless с локальным socks5-inbound, sing-box в
   главном процессе — tun2socks-мост (`SingBoxConfigBuilder.buildXrayBridge()`).
   Тумблер «Xray Core для VLESS/VMess/Trojan/SS» — Настройки → Туннель.
   **Подтверждено на устройстве** (OnePlus CPH2747): VLESS через Xray Core
   поднимается и передаёт трафик. Реальный API (`LibXray.invoke(requestJson)`,
   `DialerController.protectFd(long)`) сверен декомпиляцией `.aar`. Подробности
   — docs/BUILD.md, раздел 2.2. Осталось по мелочи: полноценная база GeoIP
   для маршрутизации по странам (сейчас только явные CIDR для приватных
   адресов) — отдельная будущая задача, не блокирует базовое подключение.
5. ✅ **(0.6.19: подпроцесс+SOCKS5→sing-box; апстрим архивирован 14.09.2026, см. docs/ECOSYSTEM.md; не проверено на устройстве)** olcRTC: gomobile-биндинг (`cnc` → локальный SOCKS5) + tun2socks в `OlcRtcCore`.
6. ✅ **(0.8.6: клиент SpaceNeuroX с патчем `scripts/wdtt-hydra.patch` как подпроцесс, только VK Teams без капчи; сервер `wdtt-server` и панель WDTT установлены и проверены на стенде WSL, туннель до сервера из приложения ещё не проверен)** WDTT: устаревший план (JNI к `libclient.so` + VK-авторизация) не используется;
   лицензия GPL-3.0, уведомление — THIRD_PARTY_NOTICES.md.
7. ~~(Опц.) UI-переключатель движка Xray↔sing-box~~ — уже есть: Настройки → Туннель, `EngineRepository.preferXray`, по умолчанию выключен (sing-box).
8. ~~статистика sing-box через `CommandClient`~~ — **сделано в 0.6.1**:
   `SingBoxRuntime` поднимает `CommandServer`, подключает `CommandClient` на
   `COMMAND_STATUS`, конфиг получил `experimental.clash_api`. Счётчики
   подтверждены на живом туннеле (росли `154 Б` → `24 КБ`). Отдельно
   починен формат: `"%.1f MB"` округлял килобайты в «0,0» — теперь
   `humanBytes()` (Б/КБ/МБ/ГБ).
9. Известные open items из 0.5.3 (не блокируют работу, чинить отдельно):
   `no available network interface` всё ещё проскакивает в первую долю
   секунды при старте подключения (до первого колбэка монитора интерфейса).
   ~~ANSI-коды цвета из лога sing-box~~ — **починено в 0.6.1**: регекс
   вырезал `[36m`, но не захватывал сам ESC (0x1B), из-за чего тот оставался
   и рисовался в UI «точками» (`.INFO.`).
10. **AmneziaWG IP/домен split tunneling паритет** (отложено при Фазе 2,
    см. выше) — делать одним пакетом с TODO №1 (`AmneziaWgCore` на `libwg-go.so`
    уже работает), и только вместе
    с правкой `HydraVpnService.establishTun()` под awareness о `netRules`
    (иначе сужение AllowedIPs даёт чёрную дыру, а не bypass). SOCKS5-мост
    SSTP/L2TP в sing-box для той же цели — отдельная, гораздо более крупная
    задача (нужен собственный userspace TCP/IP-стек уровня gVisor netstack);
    заводить как отдельную инициативу, если/когда понадобится.
11. ✅ **(сделано в 0.6.17, не проверено на устройстве — см. CHANGELOG)** Наблюдаемость и переподключение туннеля (Фаза 7a-7c в дорожной карте
    выше) — главный найденный на аудите 19.09.2026 пробел: поднятое
    соединение никем не наблюдается, разрыв/смена сети не меняют
    `VpnState.state`, переподключения нет. 7a сделана в 0.6.14 для
    SSTP/L2TP/Xray; **осталось в 7a:** найти в libbox признак смерти
    `BoxService` (сверять декомпиляцией `libbox.aar`, как API Xray в 0.6.6) —
    без него основной движок не покрыт. Дальше по порядку: 7b (бэкофф +
    `RECONNECTING` + Kill Switch на всё время) → 7c (`NetworkCallback` и
    `setUnderlyingNetworks()` в самом `HydraVpnService`).
12. ✅ **(сделано в 0.6.17 — poll в TunBridge, атомики, Restart-таймер и LCP Echo; on-device не проверено)** Потоки и ресурсы userspace-ядер (Фаза 7d): `TunBridge.stop()` не
    разблокирует `tun-ppp-read` и не закрывает потоки ввода-вывода tun;
    счётчики трафика — не атомарные; в `PppSession` нет Restart-таймера
    ConfReq и своего LCP Echo-Request. Чинить вместе с TODO №2 (on-device
    SSTP/L2TP) — без живого сервера половину этого не проверить.
13. ~~**Мелкая страховка от крэшей и деградации** (Фаза 7e)~~ — **сделано в
    0.6.15**: все семь пунктов (голые старты foreground-сервиса,
    `UncaughtExceptionHandler`, неатомарный `VpnState.log()` и
    неограниченная очередь `LogStore`, параллелизм `measureAllPings()`,
    транзакция при обновлении подписки, double-checked locking в
    `AppDatabase.get()`). Живьём не проверено ничего, кроме ограничителя
    лога (6 unit-тестов, прогнаны).
14. **Хвосты 0.7.13–0.7.15 (проверки)** — `docs/ROUTING.md`, «Ограничения»: перебор стратегий и TG WS на
    живых провайдерах/Telegram, `tg://socks` в установленный Telegram, обновление ярлыков на чистой установке Windows/Linux, обновление скриншотов README. iOS-паритет (вкладки
    «Маршрутизации», настройки подбора, TG WS) сделан в 0.7.20 — проверен сборкой в CI, на устройстве — нет.

## Карта кода

Полная раскладка — `docs/ARCHITECTURE.md`; маршрутизация, обход DPI, TG WS и geo-базы — `docs/ROUTING.md` (там же таблица файлов).

```
app/src/main/java/ru/gidravpn/hydra/          Android (Compose)
  data/model/         Protocol, ServerProfile, SplitTunnel, EngineToggles …
  data/subscription/  LinkParser, SingBoxConfigBuilder, XrayConfigBuilder, ByeDpiLink, GeoAssets …
  data/routing/       RouteConfig, RoutePlan (правила, группы, цепочки, RoutePlanApplier) — копия shared
  data/dpi/           DpiStrategies, DpiArgs, DpiProbe, DpiProbeSettings — копия shared
  data/geo/           GeoStore, GeoModels, GeoRuntime (геобазы: источники, обновление, откат)
  data/net/ data/repository/ data/db/ data/backup/ data/botaccount/ data/update/ data/work/ data/stats/ data/log/
  vpn/                HydraVpnService, SocketGuard, VpnState; vpn/core: VpnCore, ByeDpiSidecar (SocksProcess), PhysicalNetwork
  vpn/ppp/            userspace-PPP (SSTP/L2TP)
  ui/                 HydraRoot, MainViewModel, LauncherIcon (activity-alias), TelegramProxy (tg://socks)
  ui/screens/         Main, Servers, Profile, Routers, Settings (хаб), RoutingHubScreen + RoutingCards (вкладки маршрутизации),
                      SplitTunnelScreen (строки приложений/правил), GeoScreen, LogsScreen, AccountStatusCard, BotAccountCard
  ui/components/      Common (Card, DropdownField, PickerDialog, BetaBadge …); ui/theme/ — палитры
app/src/native/…/vpn/core/   SingBoxCore, XrayCore, AmneziaWgCore, SstpCore, L2tpCore, PptpCore, OlcRtcCore, OpenFluxCore, ByeDpi (план маршрутов + подпроцессы + TG WS) …
app/src/stub/…/vpn/core/     StubCore (симуляция для stub/CI)
shared/src/commonMain/…/     общий JVM-код Android+ПК: data/{model,subscription,routing,dpi,tgws,geo,stats}, router, bot, update, vpn/ppp
desktop/src/main/…           Compose Desktop: AppController, Store, Appearance (темы, значки), core/{CoreRunner, DesktopConfig, LauncherIcon, SelfUpdate …}, ui/{HydraApp, RoutingScreen, DpiRoutesScreen, Dropdowns, SettingsScreen …}, tray/
desktop/src/lite/…           Hydra Classic (Swing, Windows 7/32-бит, Linux x86/armv7): HomePanel, ServersPanel, RoutingPanel, DpiPanel …
ios/                         SwiftUI + Network Extension: Hydra/ (экраны), HydraTunnel/, HydraAWG/, Packages/HydraKit (общая логика), Packages/CiaDPI, Bridge/ (gomobile)
scripts/                     release.sh, build-{libbox,core,awg,olcrtc,openflux,byedpi,spoofdpi,wdtt,trusttunnel}.sh, build-awg-server.sh, build-wdtt-server.sh, check-updates.sh, package-*.sh, desktop-e2e.sh
docs/   ROUTING · PROTOCOLS · SECURITY · BUILD · ARCHITECTURE · SERVICES · PANELS · ECOSYSTEM · MULTIPLATFORM · ROADMAP · HISTORY · HANDOFF_ROUTERS …
CHANGELOG.md   — детальный лог по версиям 0.1.0 → 0.8.6 (главный источник контекста); docs/README.md — карта документации
```

## Честные оговорки

- **0.8.6 — Hiddify-Manager, все обходы DPI в одном месте, WDTT, Slipstream (стабильный выпуск 26.12.2026).** Проверено: тесты общей части,
  ПК (420) и Android (`testStubDebugUnitTest`); полный конвейер CI по всем платформам, `verify-payloads`, установка без прав администратора
  (Windows 2022 и 2025); живые установки на стенде WSL — Hiddify-Manager (`HiddifyLiveTest`) и сервер WDTT (`WdttServerLiveTest`); копия базы
  `x-ui` на работающей панели (`sqlite3 .backup`, `integrity_check` — ok); `winws` и `winws2` от администратора на машине сборки (перехват
  стартует); release-APK на эмуляторе `hydra35` (поверх 0.8.2-a4, с сохранением данных, экраны открываются, падений в журнале нет).
  **Не проверено:** мастер подбора обхода DPI на провайдере с подменой DNS и сам обход заблокированного сайта zapret / zapret2 (на эмуляторе
  после «Начать» экран вернулся к исходному виду — причина не разбиралась); ноды и копии Hiddify, Slipstream из приложения, диалог удаления
  на настоящей установке; iOS на устройстве (правки мастера компилируются только в CI); самообновление установленного приложения новым скриптом
  (проверен только на макете каталога); туннель с новым ядром на телефоне; панели на VPS. Телефонные скриншоты README сняты вслепую, по дереву
  экрана — глазами не просматривались. Подробно — `docs/versions/0.8.6.md`, разделы «Проверено вживую» и «Не проверено вживую».
- **0.8.1 — панели 3x-ui, s-ui, x-ui (выпуск 15.10.2026 = 0.8.1-rc2).** Проверено: тесты Android 196 / ПК 150; живой Linux (WSL) — три панели, трафик через REALITY ядром Xray; эмулятор с release-APK. **Не проверено:** телефон и VPS владельца на rc2 (трафик из РФ через Xray, сертификаты s-ui/x-ui, WebView, туннель); AWG arm64/armv7.
- **0.8.1-b — панели (бета, ветка `claude/0-8-1-alpha`).** Проверено: тесты Android 195 / ПК 132; живой Linux (WSL): 3x-ui, s-ui 1.6.4, x-ui 1.14.0 —
  установка, вход, второе устройство, удаление и очистка; AmneziaWG — весь путь rc4. **Не проверено:** VPS, телефон владельца, HTTPS панелей, WebView.
- **Windows: Kaspersky (0.7.20+) может блокировать Hydra** (`PDM:Trojan.Win32.Generic`) — не исправлено: предупреждение в README и заметках релизов, план — `docs/versions/0.7.21.md`.
- **0.8.1-a (14.10.2026, не выпущена, ветка `claude/0-8-1-alpha`):** панель 3x-ui по токену API и новые понятные экраны «Мои серверы» (ПК, Android); проверено в WSL и на эмуляторе, на VPS и в release-сборке — нет; осталось: s-ui, x-ui, HTTPS панели, WebView, Keystore, релиз альфы — см. `docs/plans/0.8.1.md`.
- **0.8.0-rc4 — «Мои серверы» сервер-сначала; AmneziaWG и ByeDPI снова работают (пре-релиз).** Проверено: юнит-тесты Android (195), ПК (111),
  HydraKit (`ManualLinkTests`, Swift в WSL); живой Linux (WSL): весь путь сервер-сначала до полной очистки и рукопожатие всех поколений AWG; эмулятор
  Android 15 (полный APK): ByeDPI и AWG передают трафик, «Мои серверы» — добавление с сохранённым входом, установка, пинг, очистка. **Не проверено:**
  настоящий VPS, телефон владельца, ПК вживую с VPS, экран ручного ввода iOS (только сборка в CI). На ПК подключение к AmneziaWG по-прежнему не
  поддерживается. Причины всех исправлений — `docs/versions/0.8.0-rc4.md`.
- **0.8.0-rc1 — «Мои серверы» (пре-релиз).** Проверено: юнит-тесты; живая установка AmneziaWG всех четырёх поколений по SSH на Linux (WSL Ubuntu, amd64) с рукопожатием и пингом; мастер целиком (`MyServersTest`); Android на эмуляторе (вход по SSH с JSch + BouncyCastle, установка, список). **Не проверено:** настоящий VPS (x64 и arm64), серверные бинари arm64 / armv7 (их собирает только CI), узел OpenFlux с живыми транспортами, iOS (его в 0.8.0 нет). 0.8.1 (панели) — только план, не начато.
- **0.7.20 — TG WS и iOS-паритет.** Проверено: юнит-тесты ПК и HydraKit (83), живые тесты против серверов Telegram (`HYDRA_LIVE_TGWS=1`): ответ DC в режимах obfuscated,
  открытый abridged и MTProto-прокси; iOS CI собрал приложение и расширение. **Не проверено:** сессия Telegram на телефоне Android (причина «Недоступен» установлена по поведению
  клиента и живым тестам на ПК) и на устройстве iOS; `TgWsServer` на Network.framework в бою; скриншоты README не обновлены.

- **0.7.19 — PPTP.** Проверено: юнит-тесты ПК (`PptpTest`: вектор RC4, MPPE stateful/stateless, GRE, сообщения, сквозной тест клиента с поддельным сервером), компиляция
  native-варианта Android (`compileNativeDebugKotlin`), Classic. **Не проверено:** реальный сервер PPTP (режимы и ключи MPPE сверены по RFC 3078/3079 и поведению pppd — возможны расхождения),
  устройство с root (`GreRelay`: `SOCK_RAW`, SO_MARK, SELinux), Windows RAS на живом сервере. iOS, Linux и macOS - PPTP недоступен (iOS: нет GRE в расширении VPN).
  Мёртвый код заготовки не удалён.

- **0.7.18 — ссылки без потерь параметров, устойчивость туннеля.** Проверено: юнит-тесты (ws `Host`, `httpupgrade`, `insecure`, QUIC без uTLS), компиляция. **Не проверено:** изменения
  `HydraVpnService` на устройстве (раздельное туннелирование «только эти», `onDestroy`); `xhttp` не поддержан (sing-box), kill switch в TUN на ПК по-прежнему не работает.

- **0.7.17 — безопасность по итогам ревизии.** Проверено: юнит-тесты `:app`/`:desktop`, сборка native в `scripts/release.sh`, подпись релизным ключом. **Не проверено на устройстве:** SSTP
  с проверкой имени хоста, диалог подтверждения импорта, повторная блокировка после смерти процесса, `-EncodedCommand` стража на Windows при принудительном завершении Hydra.
  Каталог с ACL для конфигов ядер при запуске от администратора - не сделан.

- **0.7.16 — системный прокси не зависает, запуск от администратора.** Проверено: сборка и юнит-тесты ПК (обычная Hydra и Classic), текст PowerShell-«стража» на Windows 11
  (процесс завершён → копия применена и удалена, реестр не менялся). **Не проверено:** перезапуск через UAC (нужно подтверждение на экране), «страж» при
  принудительном завершении Hydra, откат прокси на Linux (GNOME/KDE) и macOS (на сборочной машине их нет — код проверен чтением и компиляцией); Android и iOS не менялись.
  Целиком от root Hydra перезапускается только в Windows — на Linux/macOS права нужны одному ядру в TUN и запрашиваются точечно.

- **0.7.15 — настройки подбора обхода DPI как в ByeByeDPI, Telegram → локальный прокси.** Проверено: юнит-тесты ПК (5 новых: JSON настроек, границы значений,
  порядок списков, подстановка SNI), компиляция Android/ПК/Classic; на эмуляторе Android — вкладка «Обход DPI», окно списков доменов, карточка настроек.
  **Не проверено:** сам перебор с новыми значениями на живом провайдере; передача `tg://socks` в установленный Telegram (на эмуляторе Telegram нет,
  проверен только путь «Telegram не установлен»); **iOS не менялся** (SwiftUI собирается только на macOS-CI): настройки подбора и кнопка Telegram
  там появятся отдельным шагом, а поле `probe`/`fake_sni` в резервной копии iOS просто пропускает.

- **0.7.14 — интерфейс маршрутизации, TG WS, значки.** Проверено: юнит-тесты ПК (в т. ч. 8 новых: ЦОД из init, разрезание сообщений,
  SOCKS-проход, правило в sing-box-плане), компиляция Android/ПК/Classic; на эмуляторе Android — вкладки «Маршрутизации», окно
  стратегий с прокруткой; на Windows — вкладки ПК, смена значка в окне и в заголовке. Живой тест `TgWsLiveTest` (`HYDRA_LIVE_TGWS=1`): WebSocket до серверов Telegram через прокси поднимается (TLS 1.2 — на 1.3 сервер отвечает
  `protocol_version`; адрес `149.154.167.51` у провайдера сборочной машины глухо блокируется, поэтому берётся адрес из DNS домена и `.220`).
  **Не проверено:** полноценная сессия Telegram через TG WS на телефоне (нужна авторизация; кадры и разбор MTProto покрыты юнит-тестами);
  обновление ярлыков Windows/Linux на чистой установке; iOS — интерфейс остался как в 0.7.13 (SwiftUI собирается только на macOS-CI), выход «tgws» там пропускается
  с предупреждением.

- **0.7.13 — обход DPI, полная маршрутизация, geo-базы.** Проверено: юнит-тесты (Android 30+ новых, ПК, Swift на Linux — 68 тестов),
  `sing-box check` для всех сгенерированных конфигов; на эмуляторе Android — профиль «Обход DPI» (tun, `libciadpi.so` дочерним процессом,
  чистое отключение без утечки tun и процессов), мастер подбора (29 из 29 сайтов), настоящее скачивание `ru-blocked` у runetfreedom.
  **Не проверено:** помогает ли обход на живых провайдерах РФ (эмулятор вне РФ — у него и так всё открывается); живой
  TUN на Windows/Linux/macOS с `ciadpi` (в CI — только сборка и дымовые проверки); весь iOS-слой (SwiftUI-экраны, пакет `CiaDPI`
  на C, запуск `ciadpi` потоком в расширении, мастер подбора через `URLSession` + SOCKS) — компилируется только в macOS-CI, на
  устройстве не запускался. На macOS/iOS у ByeDPI нет `fake`/`disorder` по TTL (Linux/Windows/Android — есть): подбор сам выберет то, что работает.
  Правил «по приложениям» на iOS нет (система не сообщает пакет), на iOS узлами-выходами служат только протоколы sing-box.
- **0.7.11 — OpenFlux 0.4.2 и официальные ссылки.** Ссылки `openflux://v1/` разбирает порт пакета `share` ядра на Kotlin и Swift (не подпроцесс
  `--parse-link`): совпадение с ядром проверено тестами на «замороженных» ссылках и сверкой с бинарём на ПК. Swift-порт
  (`OpenFluxShare.swift`, DEFLATE на чистом Swift, экспорт несжатыми блоками) и шаги TestFlight в `ios.yml` не компилировались
  локально — первая проверка в macOS-CI. Скорость в моменте не сверена с `/proc/net/dev` на эмуляторе. Список пакетов пресета
  «Российские приложения напрямую» составлен по памяти, на устройствах не сверялся. **Не вошло и перенесено:** проверка
  SmartCaptcha во встроенном браузере и карточка состояния транспортов (нужен IPC-клиент `transport/ipc`), зеркало обновлений
  и загрузка через туннель, пресет для ПК, хвост 7a.
- **0.7.10 — olcRTC и OpenFlux везде.** iOS: клиенты собраны вместе с libbox одной gomobile-сборкой (`ios/Bridge/build.sh`,
  модуль Go с replace на закреплённый клон OpenFlux — его пакет `mobile` объявлен как `openflux-mobile`); проверено только
  сборкой в macOS-CI, память расширения с WebRTC не замерена. Android: OpenFlux `direct` проверен на эмуляторе с exit-узлом
  на хосте; olcRTC доходит до XMPP Jitsi, но публичный meet.jit.si требует токен — живой комнаты не было. **Перед релизом
  пересобирать клиентов** (`scripts/build-openflux.sh`, `scripts/build-olcrtc.sh`): в 0.7.8–0.7.9 в APK уходил устаревший
  OpenFlux из `app/libs`, не знавший `--transports`.
- **0.7.9 — обрывы при смене сети.** Причина зависаний Xray/sing-box на Android найдена и воспроизведена на эмуляторе
  (локальный Shadowsocks, `svc wifi disable/enable`, 2,6–2,7 ГБ потоками): монитор сети в `HydraPlatformInterface` уводил
  ядро на мобильную и не обрабатывал `onLost`. Исправлено и проверено там же; **на телефоне с настоящим LTE/5G и живым
  сервером — не проверено**. ПК: автопереподключение при смене сети (`NetWatch`) — собрано и покрыто сборкой, вживую не
  гонялось. Темы Android (Material You) — на эмуляторе; темы/иконки ПК — сборка; iOS — только macOS-CI.
  Стенд для повторения: CHANGELOG 0.7.9 → «Проверено»; трафик гнать от root-uid (`nc` из `adb shell`), uid замороженного
  приложения Android 15 режет сам.
- **0.6.25 — клиенты для Windows, Linux, macOS.** Desktop-клиент (Compose Desktop +
  sing-box процессом) написан заново: заготовка 1936f1d была консольным «Core Test» без
  UI и ядра. Проверено: юнит-тесты, `sing-box check` всех конфигов, реальный трафик через
  локальный сервер в режимах PROXY и TUN на раннерах всех трёх ОС (desktop-e2e.sh),
  дымовой запуск каждого пакета; локально на Windows — MSI/EXE/ZIP и прокси-режим.
  **На живом сервере владельца desktop не проверялся**, TUN локально не запускался
  (нужен администратор). Android: снята зависимость `app` → `:shared` (одинаковые имена
  классов с разной реализацией — в APK попадала случайная копия), пересобраны оба флейвора;
  на устройстве 0.6.25 не проверялся. Релиз теперь публикуется только со всеми платформами.
- **0.6.24 — iOS-клиент и эмулятор.** iOS собирается в CI (macOS, без подписи), на iPhone не
  запускался. На Android-эмуляторе (`sdkmanager` — образ android-35 google_apis x86_64, WHPX)
  проверены функции 0.6.23, см. CHANGELOG. Главная находка: SSTP на Android не соответствует
  MS-SSTP и работать не мог; PPP-часть исправлена и покрыта тестами, транспорт — в 0.6.25.
- **0.6.23 — Фаза 8 одним релизом, без телефона.** Собрано (stub + full), юнит-тесты
  зелёные, включая миграцию Room на Robolectric. На устройстве не проверено ничего из
  нового: виджет, плитка с локацией, ярлыки, блокировка, IPv6 «через туннель», TV-раскладка.
  Заодно найдено: 0.6.22.2 ушёл с дважды перекодированным `MainViewModel.kt` (мусор вместо
  русских строк журнала) — исправлено, и CI теперь это ловит. Урок: не править исходники
  perl-однострочником, который читает вставку с `:utf8`, а сам файл — байтами.
- **0.6.6/0.6.7 — Xray Core: от «собралось» до реально подтверждённого
  подключения на устройстве потребовалось пройти пять отдельных живых
  багов подряд** (классический урок 0.5.3/0.5.4: "собирается" ≠ "работает
  на телефоне", здесь — в разы длиннее обычного). Пользователь прислал
  скриншоты настроек стороннего Xray-based клиента (INCY) и попросил
  довести Hydra до паритета; `XrayCore` был чистой заглушкой
  (`throw NotImplementedError`). Go 1.27/gomobile поставлены на машину
  разработки, `libXray.aar` собран официальным скриптом `XTLS/libXray`.
  1. **Два Go-рантайма в одном процессе.** Первая идея — Xray (headless
     socks5) + sing-box-мост в ОДНОМ процессе — не собралась:
     `checkNativeDebugDuplicateClasses` (`libbox.aar`/`libXray.aar` —
     независимые `gomobile bind`, каждый со своей копией generic-обвязки
     gobind `go.Seq`/`go.Universe`/`go.error`; апстрим `XTLS/libXray`
     прямо предупреждает — Go не поддерживает два рантайма в процессе).
  2. **Наивный дедуп классов — грузит не ту `.so`.** Попытка оставить одну
     копию `go.*` (от libbox) прошла сборку, но в проце `:xray` тянула
     `libbox.so` вместо `libgojni.so` — `UnsatisfiedLinkError` на
     `LibXray._init()`. `go.Seq.<clinit>` зашивает имя библиотеки
     (`System.loadLibrary("box")` vs `"gojni"`) на этапе сборки — копии не
     взаимозаменяемы.
  3. **Переименование пакета тоже не работает.** Попытка `go`→`xraygo`
     через ASM чинит п.2, но JNI у gomobile — implicit linking:
     `libgojni.so` экспортирует `Java_go_Seq_init` (по ИСХОДНОМУ имени
     класса), переименование класса ломает эту привязку, а не чинит.
  4. **Единственный рабочий вариант — изолированный `DexClassLoader`.**
     Классы Xray грузятся в процессе `:xray` из отдельного `classes.dex`
     (нетронутый `classes.jar` → `d8`, задача `libXrayToDex`), `.so` — из
     обычных `jniLibs` (`extractLibXrayNativeLibs`). Дальше ещё три живых
     бага: (a) ART отказывался грузить dex, пока файл был доступен на
     запись самому процессу — `dexFile.setReadOnly()`; (b) обычный
     `parent`-classloader у `DexClassLoader` всё равно ДЕЛЕГИРУЕТ поиск
     классов родителю первым — а родитель (classloader процесса) видит
     `go.Seq` от libbox (та же проблема п.2, но через делегацию, а не
     dex-merge) — фикс: `parent = null` (только boot-classloader, без
     classpath приложения); (c) `fdsan`-краш в `HydraVpnService`: код
     отката при ошибке подключения всегда пытался закрыть и
     `ParcelFileDescriptor`, и raw fd через `adoptFd()` — безопасно, пока
     ядро детачит fd СРАЗУ (как sing-box), но `XrayCore` мог упасть РАНЬШЕ
     detach — двойное закрытие одного номера fd валило процесс SIGABRT.
  5. **`geoip:private` без `geoip.dat`.** Последняя ошибка была уже внутри
     самого Xray — `routing.rules` ссылались на `geoip:private`, а файла
     базы GeoIP в embedded-сборке нет; заменено на явные CIDR приватных
     диапазонов (RFC 1918 + loopback/link-local), без внешних файлов.
  **Подтверждено на реальном устройстве** (OnePlus CPH2747, live-тест
  09-2026): VLESS-соединение через Xray Core поднимается, лог показывает
  реальный туннель. Полноценная база GeoIP для гео-маршрутизации по
  странам — отдельная будущая фича (не нужна для базового подключения),
  см. спавненную задачу про `geoip.dat`.
- **0.6.5 — все релизы 0.5.1–0.6.1 были подписаны Android debug-ключом,
  не релизным.** `scripts/release.sh` собирал `assembleXxxDebug`, а не
  `assembleXxxRelease` — `keystore.properties`/`signingConfigs` в
  `app/build.gradle.kts` существовали с 0.6.1, но реально ни разу не
  использовались до этого релиза. Debug-ключ уникален на каждой сборочной
  машине, поэтому любой следующий релиз с настоящей подписью в любом
  случае стал бы несовместимым обновлением — обнаружено раньше, чем это
  случилось само по себе (`apksigner verify` на APK из v0.6.1 → `CN=Android
  Debug`). Заодно всплыло: из-за `applicationIdSuffix` debug build type
  у всех прошлых релизов был `applicationId=ru.gidravpn.hydra.debug`, а не
  `ru.gidravpn.hydra`. Исправлено: сгенерирован `Hydra.jks` (RSA 4096,
  хранится вне репозитория), `scripts/release.sh` переключён на
  `assembleStubRelease`/`assembleNativeRelease`, добавлена проверка
  `apksigner verify` после сборки (публикация блокируется, если сертификат
  снова `Android Debug`). **Следствие**: 0.6.5 для тех, кто уже поставил
  0.5.1–0.6.1, — не апдейт, а отдельное приложение (другой `applicationId`
  и подпись); нужно ставить рядом и вручную удалять старую версию.
  Начиная с 0.6.5 все релизы на одном ключе — обновления дальше штатные.
- **0.6.0 — главный урок: не доверяй утверждению «native собрать нельзя»,
  проверь `ls app/libs/`.** Весь цикл разработки 0.6.0 шёл на stub-сборке,
  и релиз 0.6.0 был сначала опубликован **только со stub-APK** (то есть
  фактически неработающим приложением) — потому что в этом файле стояла
  фраза «нативные ядра недоступны офлайн», унаследованная с прошлых версий,
  и она принималась на веру без проверки. На деле `libbox.aar` (48.9 МБ,
  sing-box 1.12.9) лежал в `app/libs/` всё это время, и
  `assembleNativeDebug` собирается за ~20 с. Ошибка вскрыта только тогда,
  когда пользователь прямо потребовал full-APK. Последствия исправлены:
  full-APK собран, проверен вживую (реальный туннель, чистый teardown) и
  приложен к релизу; поставлены три защиты от повторения (см. «Защита от
  пустых релизов» ниже). Паритет IP/домен-маршрутизации для
  AmneziaWG/SSTP-L2TP по-прежнему сознательно не сделан — см. TODO №10.
- **0.5.5**: пользователь сам нашёл и сообщил баг «Отключено» в UI при
  реально ещё активной VPN-сети системы (интернет полностью пропадал) —
  не был найден предыдущим раундом живого тестирования, поскольку тесты
  проверяли `dumpsys connectivity` вскоре после первого же цикла
  подключение/отключение, а не десятки секунд спустя, и не переустанавливали
  APK между проверками (что маскировало утечку — сырой fd tun-интерфейса,
  переданный sing-box через `detachFd()`, не гарантированно закрывался
  библиотекой на её стороне). Урок: `dumpsys connectivity` сразу после
  отключения — недостаточная проверка, если владение fd передано сторонней
  нативной библиотеке.
- **0.5.4**: второе устройство в матрице живой проверки — Realme X2 Pro
  (Android 11). Живой тест переключения серверов на реальном устройстве
  сразу вскрыл утечку core/tun при повторном `connect()` и полностью
  нерабочее живое переключение сервера (см. CHANGELOG.md) — оба бага
  невозможно было заметить без реального многократного подключения/
  переключения на устройстве. Split tunneling по приложениям проверен и
  подтверждён рабочим (`dumpsys connectivity`, точный UID-диапазон).
- **0.5.3**: первая версия, реально проверенная живым подключением на
  физическом устройстве (OnePlus 15, Android 16) — до этого весь native-flavor
  был проверен только статически/сборкой. Живая проверка сразу же вскрыла
  два краша (порядок инициализации `VpnState`, JNI-краш монитора интерфейса)
  и полное отсутствие интернета после подключения (см. CHANGELOG.md), которые
  не могли быть найдены без реального устройства. Урок: "собирается" и
  "проходит статический анализ" — не то же самое, что "работает на телефоне".
- **0.5.2**: исправлен краш при подключении VPN на реальных устройствах
  Android 14+ (`foregroundServiceType="systemExempted"` требовал
  signature|privileged-разрешения, которого у стороннего приложения нет —
  см. CHANGELOG.md) и краш userspace-PPP на битых TCP-пакетах
  (`TunBridge.fixChecksums`, отсутствовала проверка границ буфера).
- **Проверено сборкой:** `:app:assembleStubDebug` и `:app:assembleNativeDebug` —
  обе BUILD SUCCESSFUL (`libbox.aar` лежит в `app/libs/`). Full-APK — 119 МБ,
  внутри `libbox.so` под все три ABI, проверен вживую на устройстве.
- **Криптография сверена с RFC:** тест-векторы RFC 1320 (MD4), RFC 2759 §9.2
  (NtPasswordHash/ChallengeHash/NtResponse/AuthenticatorResponse) и
  RFC 3079 §3.5.1 (GetMasterKey) совпадают побайтово (jshell-проверка).
  L2TP — сверен с RFC 2661 (номера AVP, обязательные поля сообщений).
- SSTP/L2TP **не проверялись на устройстве** против реального сервера
  (SoftEther/Mikrotik) — согласование PPP, crypto-binding, SNAT в `TunBridge`
  требуют on-device теста.
- Бинарники/код сторонних проектов не распространяются — поддержаны форматы
  ссылок и точки интеграции. Лицензии: см. `THIRD_PARTY_NOTICES.md`.
- Самый подробный контекст «что и почему» — в `CHANGELOG.md` и `docs/PROTOCOLS.md`.
