# Мультиплатформенность

Статус на 0.8.7-b: **Android, Windows, Linux, macOS — рабочие клиенты; iOS — собирается в CI
без подписи.** Каждый релиз публикуется только со всеми платформами (`.github/workflows/release.yml`).

| Платформа | Клиент | Ядро | Сборка / проверка |
|---|---|---|---|
| Android | `app/` (Jetpack Compose) | libbox (hiddify-sing-box `b6df084`), Xray, AWG, olcRTC, OpenFlux, SSTP/L2TP | локально `scripts/release.sh` (подпись) + `android.yml` |
| Windows 10/11 x64 | `desktop/` (Compose Desktop) | sing-box (форк hiddify-sing-box) + Xray-core 26.11.9 + TrustTunnel процессами | `desktop.yml` на `windows-latest`: MSI, EXE, portable ZIP |
| Linux x64 / arm64 | `desktop/` | sing-box (форк hiddify-sing-box) + Xray-core 26.11.9 + TrustTunnel процессами | `ubuntu-24.04`, `ubuntu-24.04-arm`: DEB, RPM, AppImage, tar.gz |
| macOS 12+ arm64 / x64 | `desktop/` | sing-box (форк hiddify-sing-box) + Xray-core 26.11.9 + TrustTunnel процессами | `macos-15`, `macos-15-intel`: DMG (ad-hoc подпись) |
| iOS | `ios/` (SwiftUI + Network Extension) | Libbox.xcframework, WireGuardKit (AWG), in-process VpnClientFramework (TrustTunnel) | `ios.yml`: неподписанный `.ipa` |

## Архитектура

```
HydraVPN/
├── app/        Android: UI, хранилище, сервисы и реализации нативных ядер
├── shared/     KMP: commonMain — модели, парсеры, маршрутизация, PPP-протокол;
│               androidMain — Room-сущности и интерфейс Android VpnCore
├── desktop/    Compose Desktop: src/main/kotlin (UI, AppController, core/*),
│               src/test/kotlin (конфиги, парсеры, хранилище, рендер экранов)
└── ios/        SwiftUI-приложение, HydraTunnel (Libbox), HydraAWG, виджеты
```

### Desktop изнутри

- **Движки** — как на Android: sing-box (все протоколы ПК) и Xray-core (VLESS/VMess/Trojan/SS).
  Xray поднимается отдельным процессом с socks-inbound на 127.0.0.1 **с паролем**, sing-box —
  мост к нему (TUN/прокси, DNS, все правила маршрутизации). TrustTunnel аналогично использует
  отдельный pinned `trusttunnel_client` → loopback SOCKS5 → sing-box; профиль без родного binary
  недоступен. Выбор — `EngineToggles` из `:shared`,
  тумблеры в Настройки → Движки. В TUN трафик самого Hydra и процесса Xray идёт мимо туннеля
  (`process_path` → direct), адрес сервера для Xray разрешается до подъёма туннеля.
- **Маршрутизация** — раздельное туннелирование по программам (`process_name`/`process_path`,
  `find_process`; INCLUDE — логическое правило с `invert`, ограниченное локальным inbound, чтобы
  не задеть раздачу в LAN), по сайтам/IP (те же `netRules`, что на Android), по странам, профили.
  Все значения проходят `core/Rules.kt` (валидация) — и из UI, и из `hydra.json`/резервной копии.
- **Ядра** — sing-box (форк hiddify-sing-box `b6df084`, та же сборка, что libbox в Android/iOS; для Classic под Windows 7 — стоковый 1.14.7) и Xray-core 26.12.22.
  Архивы форка собирает `scripts/build-core.sh` и публикует в релиз `deps`; Gradle-задача `downloadSingBox` скачивает их с зеркала, **сверяет SHA-256**
  (закреплены в `desktop/build.gradle.kts`) и кладёт в ресурсы пакета своей ОС/архитектуры.
- **Конфиг** — `DesktopConfig` поверх общего `SingBoxConfigBuilder`: outbound, DNS,
  sniff/hijack-dns, geo-правила — те же, что в Android; платформенная часть заменяется:
  tun с `auto_route`+`strict_route` (маршруты ставит sing-box) или mixed-inbound
  127.0.0.1; WireGuard — endpoint (схема 1.12); clash_api на 127.0.0.1 с секретом.
- **Режимы.** «Системный прокси» (по умолчанию) — без прав администратора; прокси ОС
  ставит/возвращает Hydra сама (`SystemProxy`: реестр+WinINet, networksetup, gsettings/KDE),
  с резервной копией на диске — после сбоя восстанавливается при следующем запуске.
  «TUN» — весь трафик: Windows — перезапуск Hydra от администратора (UAC; с 0.7.16 — и в режиме прокси: «Настройки → Права администратора», меню трея);
  Linux — копия ядра с `cap_net_admin` (однократно `pkexec setcap`); macOS — ядро от root
  через системный запрос пароля.
- **Обход DPI и Telegram (0.8.6).** Все движки в одном месте («Маршруты» → «Обход DPI»): ByeDPI, SpoofDPI, zapret и zapret2 (ПК, Windows 10+); локальные прокси (`ciadpi`/`spoofdpi`) — подпроцесс-`Sidecar`, порт 10880; TG WS — внутри процесса Hydra (`TgWsProxy`,
  порт 10881; процесс Hydra в TUN исключён, как и ядра); план маршрутизации (`AppController.buildPlan`) поднимает нужное до sing-box, `CoreRunner` останавливает
  при отключении. Вкладки «Маршрутов» — `RoutingScreen`/`DpiRoutesScreen`, выпадающие списки — `Dropdowns.kt`; Classic — Swing-панели. Значок — `Appearance.kt` + `core/LauncherIcon.kt`
  (окно, трей, ярлыки Windows/Linux, Dock macOS). Подробно — `docs/ROUTING.md`.
- **Проверка соединения** — после старта HTTP-запрос через outbound proxy (clash_api
  `/proxies/proxy/delay`). «Подключено» показывается только если он прошёл.
- **Данные** — один JSON: `%APPDATA%\Hydra`, `~/Library/Application Support/Hydra`,
  `~/.config/hydra`.

### Что проверяется в CI на каждой ОС (`desktop.yml`)

1. `:desktop:test` — конфиги для 9 протоколов × 3 ОС × 2 режима, разбор ссылок (IPv6,
   `+` в паролях, base64 с переносами), хранилище, рендер всех экранов в PNG.
2. `sing-box check` каждого сгенерированного конфига настоящим ядром.
3. `scripts/desktop-e2e.sh` — **реальный трафик**: локальный сервер Shadowsocks 2022 +
   клиент из конфига Hydra; PROXY (HTTP, SOCKS5, clash_api delay) и TUN (curl без прокси
   должен пройти через tun-in → proxy).
4. `scripts/package-desktop.sh` — пакеты, проверка, что ядро и geo-базы внутри,
   дымовой запуск собранного приложения (20 с).

## Android и `:shared`

С 0.8.2 Android подключает `:shared` напрямую: `implementation(project(":shared"))`.
Общие модели, парсеры, DPI/geo/routing, PPP и серверные инструменты существуют в одном
экземпляре в `:shared`; прежние копии из `app` и Gradle Sync-задачи удалены.
Android-специфичные Room-сущности и `VpnCore` находятся в `androidMain`, а привязка
строковых ресурсов — в `app/data/model/UiText.kt` и Android UI.

## Ограничения (честно)

- На ПК доступны протоколы ядер sing-box и Xray: VLESS/REALITY, VMess, Trojan, Shadowsocks,
  Hysteria2, TUIC, WireGuard, а также TrustTunnel, olcRTC/OpenFlux/ByeDPI, SpoofDPI, zapret и zapret2 (ПК, Windows 10+) и PPTP на Windows.
  AmneziaWG 1.0–3.x — Android и ПК (0.8.7, эндпоинт `awg` форка sing-box; в Hydra Classic для Windows его нет); SSTP, L2TP — только Android; WDTT — Android, ПК (0.8.6) и iOS (0.8.6, внутри расширения); iOS TrustTunnel работает через in-process
  dynamic VpnClientFramework и SOCKS5-мост, без подпроцесса.
- Kill switch на ПК — только в режиме «Системный прокси» (прокси ОС остаётся на мёртвый порт).
  В TUN блокировки на уровне брандмауэра нет: при обрыве до переподключения трафик идёт напрямую.
- Раздельное туннелирование по программам в режиме «Системный прокси» касается только программ,
  которые ходят через системный прокси; для всех программ — режим TUN.
- Язык интерфейса на ПК выбирается в Настройках (`System`, `Русский`, `English`, `Українська`, `فارسی`, `简体中文`)
  и сохраняется в `hydra.json`; общий каталог на 5 языков используется и Desktop (Compose + Classic/Lite), и Shared.
- Пакеты не подписаны сертификатами издателя (Windows — SmartScreen, macOS — не
  нотаризовано, нужно «Всё равно открыть»).
- Язык интерфейса ПК выбирается в Настройках и сохраняется в `hydra.json`.
- iOS не запускался на iPhone: для Network Extension нужен платный Apple Developer Program.
- Каталоги `desktop/src/commonMain|desktopMain|desktopTest` и скрипты
  `scripts/build-desktop.sh`, `package-*-{msi,deb,appimage}.sh` — нерабочая заготовка
  1936f1d, не компилируются и не используются; к удалению.

## Сборка локально

```bash
gradle :desktop:test                     # тесты + конфиги в desktop/build/singbox-configs
gradle :desktop:run                      # запустить клиент
scripts/package-desktop.sh windows-x64   # пакеты своей ОС в dist/
```
