# Архитектура

## Слои

```
┌───────────────────────────────────────────────────────────┐
│  UI (Jetpack Compose)                                       │
│  HydraRoot → Main / Servers / Profile / Routers / Settings  │
│  Settings → Маршрутизация (RoutingHubScreen, 4 вкладки)     │
│            / DNS и профили / Geo-базы / Логи / …            │
└───────────────┬───────────────────────────────────────────┘
                │ StateFlow
┌───────────────▼───────────────────────────────────────────┐
│  MainViewModel (AndroidViewModel)                           │
│  — выбор сервера, connect/disconnect, импорт, split tunnel  │
└───────────────┬───────────────────────────────────────────┘
                │
┌───────────────▼───────────────────────────────────────────┐
│  Data                                                       │
│  ServerRepository ── Room (ServerDao / SubscriptionDao)     │
│                   ── SubscriptionFetcher (OkHttp)           │
│                   ── LinkParser / WireGuardParser           │
│                   ── SingBoxConfigBuilder / WireGuardConfig │
│  SplitTunnelRepository ── DataStore (настройки split)       │
└───────────────┬───────────────────────────────────────────┘
                │
┌───────────────▼───────────────────────────────────────────┐
│  VPN                                                        │
│  HydraVpnService (android.net.VpnService)                   │
│    ── tun (split tunneling правила из DataStore)            │
│    ── SocketGuard (protect: SSTP-TLS / L2TP-UDP сокеты)     │
│  VpnCore (interface, по Protocol.engine)                    │
│    ├─ SingBoxCore   (native, libbox.aar; HydraPlatformInterface)  │
│    ├─ XrayCore      (nativeXrayReal, libXray.aar; отдельный      │
│    │                 процесс :xray, мост — sing-box)             │
│    ├─ AmneziaWgCore (native, libwg-go.so)                        │
│    ├─ SstpCore / L2tpCore (native, userspace PPP)                │
│    ├─ PptpCore      (native, PPP + GRE через root-помощник)      │
│    ├─ WdttCore / OlcRtcCore / OpenFluxCore / TrustTunnelCore     │
│    │                 (native, подпроцесс → SOCKS5 → sing-box,    │
│    │                 SocksBridgeCore; Wdtt и OlcRtc — BETA)      │
│    └─ NoopCore      (flavor stub — симуляция)                    │
│  vpn/ppp: Md4, MsChapV2, Ppp, PppSession (+CCP/MPPE), TunBridge  │
│  vpn/pptp (из :shared): PptpProtocol, Mppe, PptpClient           │
│  VpnState — общая шина состояния (StateFlow)                     │
└───────────────────────────────────────────────────────────┘
```

## Ключевые решения

**Product flavors `stub` / `native`.** Нативные ядра — тяжёлые Go-бинарники
(`.aar`, десятки МБ на ABI). Flavor `stub` собирается без них и симулирует
соединение — удобно для разработки UI и CI. Flavor `native` подключает
`libbox.aar` / `libXray.aar` через `nativeImplementation`. Класс
`CoreFactoryProvider` определён в обоих sourceSet'ах (`src/stub`, `src/native`);
в вариант попадает ровно один. Userspace-ядра (SSTP/L2TP/PPTP/WDTT/olcRTC/AWG)
лежат в `src/native`, но не требуют .aar — код на чистом Kotlin.

**Единый профиль сервера.** `ServerProfile` — одна таблица Room. Специфичные
поля протоколов (REALITY pbk/sid, obfs, WG-ключи, AWG-обфускация, PPP-креды)
лежат в `extra` как JSON, чтобы не плодить таблицы.

**Конфиг генерируется, а не хранится.** `SingBoxConfigBuilder` строит полный
JSON sing-box (tun-inbound + proxy-outbound + маршрутизация) из `ServerProfile`
в момент подключения. Аналогично `XrayConfigBuilder` для Xray и
`WireGuardConfigBuilder` (.conf/uapi) для amneziawg-go.

**tun принадлежит VpnService.** Дескриптор поднимается в `HydraVpnService`
и передаётся ядру. Для sing-box `PlatformInterface.openTun()` возвращает этот
fd. Для Xray/olcRTC нужен мост tun2socks. Для PPP-ядер `TunBridge` перекачивает
пакеты между tun и PPP-сессией (SNAT 172.19.0.1 ⇄ IPCP-IP + чек-суммы).

**Userspace-PPP вместо системных стеков.** L2TP/SSTP реализованы на Kotlin:
не нужен root, нет зависимости от удалённых системных стеков Android.
PPTP (0.7.19) требует raw-сокета для GRE: на Android он открывается root-помощником
(`GreRelay`), без root ядро сообщает причину; на Windows — встроенный RAS. Transport-сокеты выносятся из-под VPN через `SocketGuard.protect()`.

**Раздельное туннелирование.** `SplitTunnelRepository` (DataStore) → правила
`addAllowed/addDisallowedApplication` в `establishTun()`. Применяется при
следующем подключении.

## Потоки данных

- **Состояние соединения:** `VpnService` пишет в `VpnState.state/logs/stats`,
  `MainViewModel` их проксирует, Compose собирает через `collectAsState()`.
- **Импорт:** deep-link/буфер → `LinkParser.parseLine` → Room; URL подписки →
  `SubscriptionFetcher.fetch` → `LinkParser.parseSubscription` → Room.
- **SSTP/L2TP:** tun → `TunBridge` (SNAT+checksums) → `PppSession` →
  transport (TLS/UDP) → сервер; обратно — тем же путём.

## Что добавилось после 0.6 (кратко)

- **`:shared` (KMP, JVM-часть)** — общий код Android и ПК: модели, парсеры, билдеры конфигов sing-box/Xray, маршрутизация, обход DPI, Telegram
  по WebSocket, клиенты бота и роутера, поиск обновлений. Приложение Android подключает модуль напрямую
  (`implementation(project(":shared"))` в `app/build.gradle.kts`) — копий общих файлов в `app/` нет. **Правя общий файл — правьте его в `shared/`.**
- **План маршрутизации** (`RouteConfig` → `RoutePlanFactory.build` → `RoutePlanApplier.apply`): конфиг sing-box строится как раньше, а правила, группы выходов,
  цепочки (`detour`) и дополнительные выходы (`dpi`, `tgws`, узлы OpenFlux/olcRTC) накладываются на готовый JSON одной функцией — одинаково для Android, ПК и
  (порт на Swift) iOS. Подпроцессы поднимает платформа: Android — `ByeDpi.kt` (`SocksProcess`), ПК — `AppController.buildPlan` + `CoreRunner`.
- **Обход DPI** (0.8.6, все движки в одном месте) — ByeDPI (`ciadpi` v0.17.3) и SpoofDPI 1.7.0 локальным SOCKS5; zapret v72.13 и zapret2 1.0.9 пакетным перехватом (Windows 10+); мастер подбора `DpiProbe` перебирает стратегии (`DpiStrategies`), настройки — `DpiProbeSettings`.
- **Telegram по WebSocket** — `TgWsProxy` внутри процесса приложения (SOCKS5 :10881, его сокеты вне tun; на ПК процесс Hydra исключён из TUN).
- **Geo-базы** — `GeoStore`: скачивание, проверка, атомарная замена, откат; sing-box читает `rule_set` типа `local`.
- **Интерфейс маршрутизации** — Android: `RoutingHubScreen` (вкладки) + `RoutingCards` (карточки) + `DropdownField`/`PickerDialog`; ПК: `RoutingScreen` (вкладки) +
  `DpiRoutesScreen` + `DropField`/`PickDialog`; Classic — Swing-панели.
- **Платформы:** Windows/Linux/macOS (Compose Desktop, `desktop/`), Hydra Classic (Swing), iOS (`ios/`, SwiftUI + Network Extension). Подробно — `docs/MULTIPLATFORM.md`.

## Что доработать до продакшена

- Реализовать полный `PlatformInterface` под целевую версию libbox
  (reference: `SagerNet/sing-box-for-android`).
- Реальный опрос статистики через libbox `CommandClient`.
- ~~tun2socks-мост для `XrayCore`/`OlcRtcCore` (например, `hev-socks5-tunnel`)~~ — не нужен: sing-box сам служит мостом (tun/прокси → SOCKS5 ядра, `SingBoxConfigBuilder.buildXrayBridge()`, `SocksBridgeCore`); `hev-socks5-tunnel` в проекте не используется.
- On-device тесты SSTP/L2TP против SoftEther/Mikrotik (см. HANDOFF).
- Измерение пинга, авто-обновление подписок в WorkManager.
- Хранение секретов: токен бота и токены роутеров — в Android Keystore (`BotAccountStore`, `RouterRepository`), резервная копия Android — v2, AES-256-GCM с ключом из пароля (0.8.5-a); секреты профилей в Room — по-прежнему открытым текстом (docs/SECURITY.md).
