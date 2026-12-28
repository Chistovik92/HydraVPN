# Экосистема: протоколы, апстримы и клиенты

Актуализировано **27.12.2026 для 0.8.6** (`versionCode = 99`, тег `v0.8.6` → `6e50b03`). Ниже сохранён исторический разбор проектов и решений; текущие закреплённые версии перед выпуском сверяются через `scripts/check-updates.sh`. Здесь — что за проекты стоят за «нестандартными» движками Hydra,
в каком они состоянии и что из этого мы используем.

## Актуальные pins 0.8.6 (26.12.2026, `app/build.gradle.kts` и `desktop/build.gradle.kts`)

| Компонент | Закреплено |
|---|---|
| sing-box / Android libbox / iOS Libbox / ПК | **hiddify-sing-box `8bbc71e`** (ветка v5; Classic для Windows 7 — стоковый sing-box **1.14.7**) |
| Xray-core / libXray | **26.11.9** |
| amneziawg-go / клиент amneziawg-android | **3.1.20261116** / коммит `5c16489` (v3.1.20260814) |
| OpenFlux (клиент) | **0.17.1** |
| ByeDPI (`ciadpi`) | **0.17.3** |
| SpoofDPI | **1.7.0** |
| zapret / zapret2 (ПК, Windows 10+) | **v72.13** / **1.0.9** |
| WDTT (клиент + `wdtt-server`) | **1.5.0** (`3c5ccb6`) |
| Slipstream (ПК, Linux) | **v0.1.1** |
| TrustTunnel | **1.3.0** |
| 3x-ui / s-ui / x-ui / NX Panel (Nexora) | **v3.12.0** / **1.6.10** / **v1.16.0** / **v0.3.0** |
| Hiddify-Manager | **v14.2.0** (установка из «Моих серверов») |
| PasarGuard | скрипты установщика **scripts@v0.1.11** (`pasarguard.sh`, `pg-node.sh`; версия панели — та, что ставит закреплённый скрипт, на стенде проверена v5.4.1) |
| Remnawave | panel **3.4.11**, node **3.4.6** |
| Caddy для Remnawave | **2.11.9-alpine** |

Все протоколы и транспорты списка владельца (Naive, ECH, AnyTLS, Mieru, Snell, SSH, WARP, Slipstream, WDTT и др.)
реализованы в 0.8.6 — см. `CHANGELOG.md` `[0.8.6-a]`–`[0.8.6]` и `docs/versions/0.8.6.md`.

## Исторический аудит движков (05.10.2026, версии — на 0.7.15)

Закреплённые версии сверяет `scripts/check-updates.sh` (запускать перед каждым релизом). Таблица оставлена как снимок 05.10.2026
с дописками по ходу выпусков; действующие версии — в таблице «Актуальные pins 0.8.6» выше (с 0.8.6 ядро — форк hiddify-sing-box `8bbc71e`,
Xray-core 26.11.9, REALITY-фикс #4520 давно в апстриме — Hydra-патч больше не накладывается).

| Движок | Где | Версия в 0.7.15 | Последняя у апстрима (10.10.2026) | Решение |
|---|---|---|---|---|
| sing-box | Android (libbox.aar), iOS (Libbox.xcframework), ПК (процесс) | **1.12.25** | 1.14.3 (ветка 1.12 — 1.12.25) | Патч ветки 1.12 — сразу. Ветка 1.13+ меняет API libbox (сервис через gRPC-`CommandServer`, `BoxService` убран; aar 49 → 85 МБ): перенос — отдельный этап 0.8.4. Все 15 Android- и 94 ПК-конфига уже принимает `sing-box check` 1.14.2 **0.8.2-b:** на Android (libbox) и iOS (Bridge) — с правкой `scripts/sing-box-reality-mlkem.patch` (SagerNet/sing-box#4520 открыт; клиент REALITY вырезал X25519MLKEM768): REALITY Vision/gRPC к Xray 26.10.10 и 26.3.27 проходит, без правки к ≥ 26.9.8 — нет (1.14.3 тоже). ПК — готовые бинари апстрима без правки, REALITY там через Xray |
| Xray-core | Android (libXray.aar), ПК (процесс) | **26.10.10** везде с 0.8.2-b (было 26.9.30) | 26.10.10 (пре-релиз по метке апстрима; стабильный 26.3.27) | Android — официальный `libXray.aar` v26.10.10 (`scripts/fetch-libxray.sh`, SHA-256 закреплён, Xray-core `701af60`; классы те же, AAR 58 МБ вместо 99); ПК — тот же коммит, все 20 Xray-конфигов проходят `xray run -test` 26.10.10. Панели (3x-ui 3.10 ставит 26.10.10) выдают настройки под свежий Xray, поэтому стабильный (отставание полгода) не берём |
| AmneziaWG | Android (`libwg-go.so`), iOS (`HydraAWG`, WireGuardKit) | amneziawg-go **v3.1.20261116** (клиент `amneziawg-android` тянул v3.1.20260814) | v3.1.20261116 | `scripts/build-awg.sh` закрепляет версию ядра. Профили 1.0 / 1.5 / 2.0 / 3.x — `AwgParams`. На ПК (0.8.7) — эндпоинт `awg` того же форка hiddify-sing-box (сборка `with_awg`), отдельного движка нет; в Hydra Classic для Windows (стоковый sing-box 1.14.7) подключения AWG нет |
| olcRTC | Android, ПК | коммит `f3ad8fb7c0d0` | он же (апстрим заархивирован) | актуально |
| OpenFlux | Android, ПК, iOS | клиент **v0.7.3** с 0.8.2-b (коммит `f12e981`; было v0.4.2) | v0.7.3 (узел node-v1.4.2) | новые транспорты Telemost и Avito (ссылки, ручной ввод), stripes у cups.online/Avito, Mail.ru через чат документа; клиент 0.7.3 работает со старыми узлами 0.4.2 (`direct`, классика и сессия — проверено); узел из «Моих серверов» ставится node-install.sh того же коммита (ядро node-v1.4.2); пересобирать перед каждым релизом (апстрим перетегирует релизы) |
| ByeDPI (`ciadpi`) | Android (`libciadpi.so`), ПК (бинарь релиза), iOS (`CiaDPI`) | **v0.17.3** | v0.17.3 | актуально (0.7.13); SHA-256 закреплены в `desktop/build.gradle.kts` |
| SSTP / L2TP / PPTP | Android (PPTP — с root), ПК (PPTP — Windows RAS) | собственный код (`PppSession`, `vpn/pptp` и др.) | — | нет апстрима; проверка на живом сервере — TODO №2 (PPTP — тоже) |
| WDTT, snolc | **WDTT 1.5.0** — с 0.8.6 (клиент + `wdtt-server` + панель WDTT, VK Teams); snolc — нет | snolc: не интегрируется | см. ниже | WDTT — подпроцесс и сервер |

Кандидаты в новые движки (NaiveProxy, OpenVPN, OpenConnect, Snell) либо перенесены в 0.8.6 как часть форка
hiddify-sing-box (Naive, ECH, AnyTLS, Snell, Mieru и др.), либо остаются в очереди (`docs/ROADMAP.md`).

## Meridian (разбор 05.10.2026)

[meridian-android](https://github.com/JinComputers/meridian-android) и
[meridian-desktop-releases](https://github.com/JinComputers/meridian-desktop-releases) — гибридный клиент (Kotlin + Go-движок),
доступ по ключу от Telegram-бота. **Лицензии нет** (приложение закрыто, открыты сборки, Go-движок и несколько документов), поэтому
код не берём — только идеи, реализуем своими силами. Что именно — таблица в `docs/ROADMAP.md`, раздел «Разбор Meridian».

## Панели управления (версии на 0.8.6)

Закреплённые установщики в «Моих серверах» (`docs/PANELS.md`): 3x-ui **v3.12.0**, s-ui **1.6.10**, x-ui (alireza0) **v1.16.0**,
PasarGuard (скрипты `scripts@v0.1.11`, SHA-256 закреплены; панель на стенде — v5.4.1), Remnawave **3.4.11** (node 3.4.6, Caddy 2.11.9-alpine), NX Panel / Nexora **v0.3.0**,
Hiddify-Manager **v14.2.0**, панель WDTT **1.5.0**. Все установщики закреплены по SHA-256 (`ScriptPins.kt`).
Marzban (последний релиз 01.2025) не предлагаем.

## olcRTC — TCP поверх WebRTC (Jitsi / Телемост / WB Stream)

| | |
|---|---|
| Апстрим | [openlibrecommunity/olcrtc](https://github.com/openlibrecommunity/olcrtc), WTFPL, Go |
| Статус | **Архивирован 14.09.2026** (read-only). Автор: проект «будет переработан и станет частью другого моего проекта»; PR и issues не принимаются, но клиент «остаётся рабочим» |
| Преемник | [owenewans/snolc](https://github.com/owenewans/snolc) — «в существенно другом виде»; готового olcrtc-модуля в `snolc-modules` пока нет |
| Клиенты | [alananisimov/olcbox](https://github.com/alananisimov/olcbox) (KMP/Compose, MIT, alpha; встраивает olcrtc; deeplink `olcbox://add?url=<URL>`; провайдеры Jazz, Telemost, WB Stream, Jitsi) · [owenewans/owenclave](https://github.com/owenewans/owenclave) (Android, форк exclave: olcrtc + подписки) |
| Формат ссылки | `olcrtc://<Provider>?<Transport>[<k=v&…>]@<RoomID>#<Key>$<MIMO>` (docs/uri.md апстрима, «URI v1») |
| В Hydra | **ПК (0.7.4):** тот же клиент, собранный из закреплённого коммита, запуск подпроцессом (`Sidecar` в `CoreRunner`). Android — `OlcRtcCore`: клиент `cmd/olcrtc` собран в `libolcrtc.so` (`scripts/build-olcrtc.sh`), запуск подпроцессом, SOCKS5 → sing-box → tun. Ссылки `olcrtc://` импортируются (в т.ч. QR), `olcbox://add?url=` — как подписка |
| Риск | Апстрим заморожен: чинить его нельзя, а Jitsi/Телемост/WB могут менять протоколы. Собираем из последнего состояния; следим за snolc |

## snolc — модульный сетевой движок (Rust)

[owenewans/snolc](https://github.com/owenewans/snolc) (Unlicense, Rust 1.98.1, v0.0.x): цепочка
`adapter → smoltcp → policy → yamux → protection → carrier`, модули — нативные плагины
(`snolc-modules`: adapter-socks5/http-connect/tun, protection-noise/dummy, carrier-tcp/ssh,
policy-local/dummy), установщик `snolpkg`, клиент `snolcNG` (десктоп + Android).
**В Hydra не интегрирован:** нет olcrtc-совместимого carrier, модули грузятся в процесс как
нативные библиотеки (вопрос доверия и сборки под Android), конфиг — `snolc.toml`. Пересмотреть,
когда появится carrier для видеозвонков и стабильный Android-клиент.

## OpenFlux — TCP-туннель с подключаемыми транспортами

| | |
|---|---|
| Апстрим | [p1neappleXpress/OpenFlux](https://github.com/p1neappleXpress/OpenFlux), GPL-3.0, Go; активен (~1,7 тыс. звёзд) |
| Транспорты | `yandex` (Яндекс.Документы, WS), `vyandex` (Volga: HTTP-релей + WS), `oneme` (MAX, WebRTC DataChannel; `--maxToken`, `--maxUid`), `cupsonline` (Centrifugo-комнаты), `mailru` (Mail.ru Документы) |
| Узел выхода | `--role exit --mode l3` (raw SNAT/DNAT, Linux + root) или `--mode l4` (gVisor, любая ОС); режим выбирает узел, не клиент |
| Опции | кодек `batched` (zstd) / `legacy` (LZ4), шифрование AES-256-GCM (`--encryption-key-file`) |
| Клиенты | Официальные (09.10.2026, v2.3.2, GPL-3.0, код UI — от meepo161/OpenFluxClient): [OpenFluxAndroid](https://github.com/p1neappleXpress/OpenFluxAndroid) — ядро gomobile-библиотекой, [OpenFluxDesktop](https://github.com/p1neappleXpress/OpenFluxDesktop) — ядро подпроцессом; общий модуль OpenFluxClientShared. Умеют: сессии из нескольких транспортов с автопереключением, проверку SmartCaptcha во встроенном браузере, мастер «Своя нода» / «Без сервера», ссылки и QR `openflux://v1/`, JS-транспорты (эксперимент). iOS — бета в TestFlight: <https://testflight.apple.com/join/BwnAcdus> (см. docs/IOS_TESTING.md) |
| Формат ссылки | **Официальный с ядра 0.4.x:** `openflux://v1/<base64url(DEFLATE(JSON))>` (`docs/links.md` апстрима; имя, ключ, контекст, кодек, режим, список транспортов), читает и строит только ядро. В Hydra до 0.7.10 — своё соглашение `openflux://<transport>?url=…&key=…#имя`; переход на официальный сделан в 0.7.11 (старые ссылки остаются читаемыми) |
| В Hydra | Android — `OpenFluxCore` (`libopenflux.so`, `scripts/build-openflux.sh`), BETA. **ПК (0.7.4)** — готовый бинарь релиза v0.7.3 (SHA-256 закреплены), подпроцесс + SOCKS5 → sing-box; транспорт `direct` (свой exit-узел) проверен вживую |
| Риск | Транспорты — чужие сервисы, которые не задумывались как канал данных: могут в любой момент закрыть такой доступ. Автор снимает с себя ответственность за применение — у пользователя ответственность за соблюдение правил сервисов |

## Обход DPI и Telegram (разбор 10.10.2026)

| Проект | Лицензия | Что это | Как мы используем |
|---|---|---|---|
| [hufrea/byedpi](https://github.com/hufrea/byedpi) | MIT | `ciadpi`: локальный SOCKS5, режет и подделывает первые пакеты соединения | движок обхода DPI (0.7.13); v0.17.3, подпроцесс на Android/ПК, статическая библиотека `CiaDPI` на iOS |
| [romanvht/ByeByeDPI](https://github.com/romanvht/ByeByeDPI) | GPL-3.0 | Android-приложение вокруг ByeDPI: «Проверка прокси» (перебор стратегий по спискам доменов), настройки подбора | эталон мастера подбора: 60 стратегий и сайты проверки взяты оттуда; в 0.7.15 — те же настройки (пауза, запросы, параллельность, таймаут, SNI, списки, свой список стратегий) |
| [xvzc/spoofdpi](https://github.com/xvzc/spoofdpi) | Apache-2.0 | `spoofdpi` (Go): локальный SOCKS5, разрезает ClientHello и переставляет куски | второй движок обхода DPI (0.8.6), v1.7.0, только сборка из исходников: подпроцесс на Android/ПК, внутри Network Extension на iOS (патч `scripts/spoofdpi-hydra.patch`) |
| [bol-van/zapret2](https://github.com/bol-van/zapret2) | MIT | `winws2`: перехват исходящих пакетов через WinDivert, стратегии на Lua (фейк, разрез, перестановка кусков); `blockcheck2` — подбор стратегии | выбор в списке «Движок» вкладки «Обход DPI» на ПК (в стабильном 0.8.6; в пре-релизах 0.8.6-a и 0.8.6-a2 — отдельная вкладка), Windows 10+: бинари релиза v1.0.9 (SHA-256 закреплён; в 0.8.6-a — v1.0.8). Это не движок профиля «Обход DPI»: работает на уровне пакетов для всех программ, требует администратора, несовместим с режимом TUN и PPTP (устройство — `docs/ROUTING.md`) |
| [bol-van/zapret](https://github.com/bol-van/zapret) | MIT | `winws`: перехват исходящих пакетов через WinDivert, стратегии `--dpi-desync*` (фейк с испорченной контрольной суммой, разрез, перестановка кусков); `blockcheck` — подбор стратегии | второй пакетный движок на ПК (0.8.6-b2): тот же список «Движок» вкладки «Обход DPI», Windows 10+, бинари релиза v72.13 (SHA-256 закреплён); ограничения те же, что у zapret2 (`docs/ROUTING.md`) |

Что проверено вживую (10.10.2026): `kws2.web.telegram.org` принимает **только TLS 1.2** (на 1.3 — alert `protocol_version`); WebSocket-апгрейд `/apiws`
с подпротоколом `binary` отвечает `101`; адрес `149.154.167.51` у провайдера сборочной машины глухо блокировался, а `.220` и `.99` (DNS домена)
работали — поэтому адрес берётся из DNS домена, запасной — из таблицы. Устройство — `docs/ROUTING.md`.

## AmneziaWG

[amnezia-vpn/amneziawg-go](https://github.com/amnezia-vpn/amneziawg-go) (ядро, Go) и
[amnezia-vpn/amneziawg-android](https://github.com/amnezia-vpn/amneziawg-android) (Android-клиент
и `tunnel/tools/libwg-go` — готовая C-shared сборка с JNI). В Hydra — `libwg-go.so`
(`scripts/build-awg.sh`). Ключи UAPI сверены по `device/uapi.go`.

## WDTT — WireGuard поверх TURN ВК (интегрировано в 0.8.6)

Поддерживаемая линия — [SpaceNeuroX/proxy-turn-vk-android](https://github.com/SpaceNeuroX/proxy-turn-vk-android)
(GPL-3.0, метка v1.5.0 от 05.12.2026, коммит `3c5ccb6`, закреплён в `desktop/build.gradle.kts` и
`scripts/build-wdtt.sh`). Исходный [amurcanov/proxy-turn-vk-android](https://github.com/amurcanov/proxy-turn-vk-android)
**заархивирован 11.09.2026**, автор отправляет к преемнику [amurcanov/csqtt](https://github.com/amurcanov/csqtt).

Как это работает: пользователю нужен свой VPS с `wdtt-server`; облако VK используется как бесплатный
TURN-релей: пакеты WireGuard клиент оборачивает в RTP-obfs (AEAD) и передаёт через TURN поверх DTLS. У клиента три способа
авторизации, и в сборку Hydra входит **только один**:

| Способ (upstream) | Что нужно | В Hydra |
|---|---|---|
| VK Teams (`creds_teams.go`) | ничего: клиент сам регистрирует гостя, создаёт звонок и получает TURN-креды (~8 ч) | **входит**, единственный способ |
| «Ссылки VK» по хэшу звонка | аккаунт VK, **VK Smart Captcha** решается автоматически (`captcha_v2*.go`) | удалено патчем |
| «Аккаунт VK» | аккаунт VK, та же капча | удалено патчем |

Автоматический решатель капчи — обход защиты стороннего сервиса от ботов — Hydra не включает: вместе с ним
из сборки удалены режимы, которым он нужен (`scripts/wdtt-hydra.patch`: минус `captcha_v2*.go`, `profiles.go`,
`creds_vkcalls.go`, флаги `-vk`, `-account-per-hash`, `-captcha-mode`, `-vk-auth`, `-vk-anon-path`, `-vk-creds-file`,
`-check-hashes`). Ручной ввод капчи пользователю не нужен: режим VK Teams капчи не требует. Гость VK Teams — гостевой
аккаунт стороннего сервиса, создаётся автоматически; лимиты upstream: не более 20 регистраций за 10 минут, полученные
креды живут около 8 часов, из кэша используются не дольше 2 часов.

Проверено 06.12.2026 на машине владельца: патч накладывается на исходный коммит, клиент собирается под
Windows/Linux/macOS (без cgo) и под четыре ABI Android (cgo + NDK); живой запуск в режиме SOCKS5 получил
реальные TURN-адреса VK Teams без аккаунта и капчи. Установка `wdtt-server` на стенде WSL и панель WDTT проверены
вживую в 0.8.6 (`CHANGELOG` `[0.8.6-b]`); туннель до настоящего `wdtt-server` из приложения и пропускная способность
ещё не проверялись.
