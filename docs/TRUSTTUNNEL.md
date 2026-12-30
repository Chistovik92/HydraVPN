# TrustTunnel в HydraVPN

TrustTunnel — открытый VPN-протокол **AdGuard** (Apache-2.0), первоначально из
AdGuard VPN, теперь отдельный проект `TrustTunnel/TrustTunnel`. Трафик TCP, UDP и
ICMP туннелируется **внутри обычного HTTPS**: **HTTP/1.1, HTTP/2 (`h2`, TCP+TLS)
и HTTP/3 (`h3`, QUIC)**. Мимикрия под обычный веб-трафик мешает DPI/троттлингу;
TLS 1.2+, SNI обязательны, проверка сертификата сервера обязательна.
Авторизация — `proxy-authorization: Basic base64(username:password)`.
Спецификация: `TrustTunnel/TrustTunnel` → `PROTOCOL.md`.

Протокол добавлен в **0.8.4** как `Protocol.TRUSTTUNNEL` / `Engine.TRUSTTUNNEL`,
additive — существующие протоколы не затронуты.

- Клиент (репозиторий пользователя в сообщении): **`https://github.com/TrustTunnel/TrustTunnelClient`**
  (C++ libs + CLI `trusttunnel_client`, + `trusttunnel_deeplink_decode`, Android/Apple adapters; Apache-2.0).
- Сервер: **`https://github.com/TrustTunnel/TrustTunnel`** (`trusttunnel_endpoint`; Linux/macOS; Apache-2.0).

## Клиент в HydraVPN

### Android

`app/src/native/.../TrustTunnelCore.kt` (`SocksBridgeCore`):

```
trusttunnel_client --config <tmp/trusttunnel.client.toml>   # TOML; 0600; удаляется в stop()
        → SOCKS5 127.0.0.1:10811 (killswitch_enabled=true, без [listener.tun])
        → sing-box buildXrayBridge → tun (маршрутизация/DNS/split — у Hydra)
```

- **Нативный бинарь `libtrusttunnel.so`** в `app/libs/trusttunnel/<abi>/`
  (arm64-v8a, armeabi-v7a, x86_64, x86), собирается `scripts/build-trusttunnel.sh`
  (Python 3.13+, CMake 3.24+, Conan 2.12.x, Go 1.18.3+, Ninja, Rust 1.95 + cargo-ndk,
  Android SDK 35+, **NDK 29.0.14206865**, upstream `platform/android`). В репозитории **не**
  поставляется; debug/CI-сборка без него возможна, но release gate требует все четыре ABI.
  Без него соединение даёт явную ошибку «в сборке нет libtrusttunnel.so».
  Android `stub`-flavor — заглушка и не содержит рабочий туннель.

### Desktop

`desktop/.../TrustTunnelDesktop.kt` запускает pinned `trusttunnel_client` как owned sidecar
с приватным TOML и inline PEM, затем использует тот же loopback SOCKS5 → sing-box мост.
Двоичный файл должен соответствовать ОС и архитектуре пакета; без него профиль недоступен,
а не подменяется другим движком. Официальные release assets и SHA-256 закреплены в
`desktop/build.gradle.kts`; `scripts/check-release-assets.sh` проверяет уже готовые пакеты.
Для Linux i686 официального asset нет: поставка возможна только после отдельной проверенной
сборки ELF32 i686 из pinned source, чужая архитектура не допускается.

### iOS

`ios/HydraTunnel/TrustTunnelRunner.swift` использует in-process dynamic
`VpnClientFramework.xcframework`: upstream `AutoSetup` создаёт `[listener.socks]`, а sing-box
владеет Network Extension TUN. Подпроцесс `trusttunnel_client` в IPA не допускается.
Исходящие native sockets привязываются к физическому wifi/cellular/wired interface; нулевой
индекс отклоняется. `scripts/build-trusttunnel-ios.sh` собирает pinned wrapper, а release gate
проверяет embed в `HydraTunnel.appex/Frameworks`, install name, `LC_RPATH` и зависимости.
Сборка и живые Network Extension tests требуют macOS/Xcode и устройство; статические проверки
на Windows их не заменяют.

### Shared

- **Shared-модель и парсер** (`Engine.TRUSTTUNNEL`, `TrustTunnelLink`, `TrustTunnelArgs`)
  задают общий формат профиля и TOML. Наличие модели само по себе не означает доступность:
  платформа обязана иметь полноценный native client правильной архитектуры.

### Конфигурация `[endpoint]` (TOML, генерируется `TrustTunnelArgs.buildToml`)
`hostname` (TLS; `sni|remote_id` → `hostname`+`custom_sni`), `addresses` (`IP:port`,
IPv6 `[..]:port`, несколько), `username`, `password`, `has_ipv6`, `client_random`,
`client_random_auth_key`, `skip_verification` (**дефолт false**), `certificate`
(inline-содержимое PEM в приватном TOML `0600`, не путь), `dns_upstreams`, `upstream_protocol` `http2|http3`,
`tls_profile`, `anti_dpi`, `name`; `[listener.socks] address=127.0.0.1:10811`;
`killswitch_enabled=true` (SOCKS listener не должен FORCE_BYPASS-пускать трафик напрямую во время recovery); `vpn_mode=general`; `post_quantum_group_enabled=true`.
Схема сверена с upstream `trusttunnel_client.toml` (`trusttunnel/README.md`).

### Импорт ссылок
- `trusttunnel://user:pass@host:port?sni=..&hostname=..&custom_sni=..&upstream=http2|http3&insecure=1&tls_profile=chrome&has_ipv6=1&client_random=..&client_random_auth_key=..&anti_dpi=1&name=..#name`
- `tt://...` (то же)
- `tt://` + `[endpoint]` TOML (вывод `trusttunnel_deeplink_decode`)
- официальные binary deep-links: modern `tt://?<base64url>` и legacy `tt://<base64url>`;
  iOS декодирует поддерживаемые формы локально pure-Swift по pinned upstream schema, без сети и FFI;
  Android/Desktop явно отклоняют оба — используйте вывод `[endpoint]` TOML или
  `trusttunnel_client.toml` (`--setup-wizard --mode non-interactive --endpoint_config ...`).
  Скрытого native/network fallback в общем Kotlin-парсере нет.
- Ручной ввод: `ManualLink` протокол `trusttunnel`.
- `Protocol.fromScheme("trusttunnel"|"tt")`, `fromId("trusttunnel")`.

## Сервер (разворачивание) — `servers.TrustTunnelServer`

Linux + systemd + root. `trusttunnel_endpoint`, `/opt/trusttunnel`, `vpn.toml`.

```bash
# 1) установка (upstream)
curl -fsSL https://raw.githubusercontent.com/TrustTunnel/TrustTunnel/refs/heads/master/scripts/install.sh | sh -s - -o /opt/trusttunnel
# 2) настройка (мастер; TLS/сертификат, пользователи, порт)
/opt/trusttunnel/trusttunnel_endpoint --setup-wizard --settings /opt/trusttunnel/vpn.toml
# 3) запуск
systemctl enable --now trusttunnel        # или: /opt/trusttunnel/trusttunnel_endpoint --config /opt/trusttunnel/vpn.toml
# 4) экспорт клиентской конфигурации (tt:// / [endpoint])
... trusttunnel_endpoint ... --export ...
```

В коде: `TrustTunnelServer.installSteps(port, firewall)` → `List<Step>` для
`Installer` (SSH); `openPortStep`; открыть порт эндпоинта (дефолт 443);
секреты пользователей заводятся отдельно и не пишутся в журнал (`Redactor`).
**Честно:** полностью неинтерактивный провижининг (Let's Encrypt, пользователи,
сервис) в upstream делается мастером; `TrustTunnelServer` даёт шаги установки +
подсказки, но **не прогонялся** против живого сервера; точные non-interactive
флаги мастера сверяйте с upstream `TrustTunnel/TrustTunnel`.

## Совместимость и ограничения

- Additive: старые `Protocol`/`Engine`, `protocolId`, `.conf`, подписки, ссылки
  не изменены; TrustTunnel выбирается напрямую по протоколу и имеет отдельную engine identity.
- sing-box **не имеет** `trusttunnel`-outbound (проверено hiddify-sing-box libbox `b6df084`) — отсюда
  отдельный нативный движок + SOCKS5-мост, а не `SingBoxConfigBuilder.outboundFor`.
- `upstream_protocol` http2/http3; пустое значение означает http2. iOS и общий Kotlin-парсер
  отклоняют `auto` и неизвестный транспорт вместо молчаливой подмены другим протоколом.
- `[endpoint]` обязан содержать непустой `addresses`; каждый адрес проверяется и должен иметь явный порт `1..65535`.
  Известные TOML string/array/boolean поля имеют строгие типы, malformed percent-encoding отклоняется, а user-info
  декодируется после разделения `username:password` без превращения `+` в пробел. Генерируемый TOML экранирует
  запрещённые control characters, поэтому round-trip не создаёт синтаксически иной или небезопасный конфиг.
- `skip_verification` и `insecure` — явный opt-in, по умолчанию **ВЫКЛ** (MITM-риск).
- На Windows официальный pinned client v1.3.0 проверен против официального endpoint v1.3.1:
  HTTP/2 и HTTP/3 дали HTTP 200 через `socks5h://`; после остановки endpoint оба запроса
  завершились ошибкой curl 97 при включённом native kill switch. Полный Hydra Desktop **PROXY h2/h3**
  дополнительно прошёл два restart/teardown цикла с HTTP/SOCKS 204 и fail-closed endpoint-loss controls.
  Живой **TUN** заблокирован отсутствием elevation и не считается проверенным; Android/iOS эти прогоны
  также не подтверждают.
- ELF class/machine, PIE/`PT_INTERP`, динамическая linkage и состав готовых пакетов проверяются
  release gates, но не заменяют живые device/Network Extension/Desktop lifecycle tests.

## Лицензии
HydraVPN (см. `LICENSE`); TrustTunnel + TrustTunnelClient — **Apache-2.0**;
добавить attribution в `THIRD_PARTY_NOTICES.md`. hiddify-sing-box libbox `b6df084` — GPL-3.0
(уже учтён в проекте).
