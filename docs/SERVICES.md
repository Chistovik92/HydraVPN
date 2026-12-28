# Сервисы и интеграции

Описания VPN-сервисов, с которыми умеет работать Hydra, и их интеграция.
Про форматы ссылок и панели подписок — [PANELS.md](PANELS.md), про
протоколы — [PROTOCOLS.md](PROTOCOLS.md).

## Собственные серверы (self-hosted)

### Xray / sing-box панели
- x-ui, 3x-ui, PasarGuard, Remnawave и любые панели, выдающие стандартные
  ссылки (`vless://`, `vmess://`, …) или base64-подписки. См. [PANELS.md](PANELS.md).
- Движок по умолчанию — sing-box; Xray — опционально.

### WireGuard / AmneziaWG
- Импорт `.conf` от любого WG-сервиса (в т.ч. генераторы конфигов AmneziaVPN).
- AmneziaWG 1.0/1.5 (Jc/Jmin/Jmax/S1/S2/H1–H4), 2.0 (I1–I5, S3/S4) и 3.x (HeaderProtectionKey, ContentPaddingAddition и др.)
  распознаются автоматически; движок — amneziawg-go.

### SoftEther / Mikrotik / RRAS (SSTP, L2TP)
- **SSTP**: Windows RRAS, SoftEther VPN Server, Mikrotik (включить SSTP-server).
  Аутентификация MS-CHAPv2 (рекомендуется — нужен для crypto-binding) или PAP.
- **L2TP**: SoftEther, Mikrotik, accel-ppp — «чистый» L2TP без IPsec
  (см. [PROTOCOLS.md](PROTOCOLS.md) про ограничения шифрования).
- Статус: реализовано на Kotlin, требует on-device проверки против реального
  сервера (см. HANDOFF, открытые задачи).

## Ознакомительные сервисы (BETA)

### WDTT — WireGuard через TURN-релей ВК
- **Что это:** обфусцированный канал поверх TURN-серверов VK Cloud. Внешне
  трафик неотличим от обычного WebRTC-медиа-ретранслята, что помогает в
  сетях с DPI-блокировками VPN-протоколов.
- **Как устроено (0.8.6):** клиент upstream `go_client` (SpaceNeuroX,
  GPL-3.0, v1.5.0) с патчем Hydra собирается как исполняемый файл
  (`libwdtt.so` на Android, `wdtt`/`wdtt.exe` на ПК) и запускается подпроцессом
  в режиме `-mode socks`: локальный SOCKS5 → sing-box → tun (`SocksBridgeCore`,
  та же схема, что OpenFlux). Аккаунт VK и капча не нужны: клиент сам
  регистрирует гостя VK Teams и получает TURN-креды (живут около 8 часов, кэшируются).
- **Что нужно:** свой сервер `wdtt-server` (адрес и пароль подключения).
- **Ссылки:** `wdtt://IP:dtls_port:wg_port:local_port:password[:hash…]`,
  `qwdtt://config?name=&peer=&hashes=&workers=&port=&pass=&dk=&raw=&direct=`
  (псевдоним `qwdtt:config`), JSON-профиль (сырой или base64). Ссылки на звонок
  (`hashes`) не используются и не хранятся. Экспорт — `qwdtt://config` без `hashes`
  (`WdttLink.kt`).
- **Статус:** BETA. Включён на ПК и Android (подпроцесс), на iOS (0.8.6) — клиент библиотекой внутри расширения; сервер WDTT и панель WDTT проверены на стенде WSL (туннель из приложения ещё не проверен).
  Тумблер — в списке движков в Настройках.
- В UI помечен плашкой BETA (`Protocol.beta = true` → `BetaBadge`).

### olcRTC — TCP поверх WebRTC
- **Что это:** транспорт, маскирующий VPN-потоки под WebRTC DataChannel
  (шум DPI-фингерпринтинга), сигналинг — через сервер `cnc`.
- **Как устроено (0.6.19+):** клиент `cmd/olcrtc` (режим `cnc`) собран как исполняемый
  `libolcrtc.so` и запускается подпроцессом; он выставляет локальный SOCKS5, а sing-box
  берёт tun и шлёт трафик туда (схема Xray-моста, `SocksBridgeCore`). Не gomobile.
- **Статус:** BETA. Апстрим **архивирован 14.09.2026** (уходит в snolc) — подробности и
  клиенты (olcbox, owenclave) в docs/ECOSYSTEM.md. Сборка — `scripts/build-olcrtc.sh`.
- В UI помечен плашкой BETA.

### OpenFlux — TCP-туннель через сервисы документов и мессенджеров
- **Что это:** клиент/узел выхода с транспортами Yandex.Docs, Volga, MAX, Cups.online, Mail.ru
  Docs; кодек zstd, опциональное шифрование AES-256-GCM. Апстрим — GPL-3.0.
- **Как устроено:** `libopenflux.so` (`--role client --inbound socks5`) подпроцессом, SOCKS5 →
  sing-box → tun — как у официального OpenFluxAndroid. Нужен узел `openflux --role exit`.
- **Ссылка:** официальная `openflux://v1/<base64url(DEFLATE(JSON))>` (ядро 0.4.x; в Hydra с 0.7.11). Старый формат Hydra
  `openflux://<transport>?url=…#имя` читается.
- **Статус:** BETA. Сборка — `scripts/build-openflux.sh`. Подробности — docs/ECOSYSTEM.md.
- В UI помечен плашкой BETA.

## Локальные помощники (без сервера)

### Обход DPI — ByeDPI, SpoofDPI, zapret, zapret2 (0.8.6, все движки в одном месте)
- **Что это:** `ciadpi` (MIT) — локальный SOCKS5, режет и подделывает первые пакеты соединения, чтобы DPI провайдера не узнал сайт; SpoofDPI 1.7.0 — второй локальный SOCKS5; zapret v72.13 и zapret2 1.0.9 — пакетный перехват WinDivert (только ПК, Windows 10+). Не VPN: IP не скрывает.
- **Как устроено:** подпроцесс на Android/ПК (`libciadpi.so`, `libspoofdpi.so`, бинари релиза), статическая библиотека в расширении VPN на iOS; порт 10880. Список «Движок» и стратегии в «Обход DPI», выход `dpi`, цепочки; **мастер подбора** по правилам blockcheck (60 стратегий или свой список, списки доменов, настройки). Подробно — `docs/ROUTING.md`.
- **Статус:** работает на всех платформах; помогает ли на конкретном провайдере РФ — зависит от провайдера (проверялось на эмуляторе и ПК вне РФ).

### Telegram по WebSocket
- **Что это:** локальный SOCKS5 (порт 10881), который гонит MTProto-поток Telegram по WebSocket поверх TLS 1.2 до `kws<N>.web.telegram.org` вместо TCP,
  который провайдеры душат. Свой сервер не нужен.
- **Как включить:** пресет «Telegram → WebSocket» (Обход DPI) или правило «подсети Telegram → Telegram по WebSocket»; кнопка «Подключить Telegram к прокси»
  (0.7.15) передаёт приложению Telegram адрес прокси.
- **Статус:** Android и ПК (0.7.14), iOS (0.7.20). Рукопожатие WebSocket проверено вживую, сессия Telegram на телефоне — нет.

## Честные ограничения (для поддержки)

| Протокол | Ограничение | Что предлагать пользователю |
|---|---|---|
| PPTP | Android — только с root (GRE через `su`), iOS/Linux/macOS — нет, Windows — встроенный RAS; MS-CHAPv2 и MPPE/RC4 слабы | SSTP / WireGuard |
| L2TP+IPsec | ESP недоступен в userspace | SSTP (TLS) или AWG |
| SSTP+PAP | Нет crypto-binding (PAP не даёт CMK) | MS-CHAPv2 |
| WDTT | Интегрирован в 0.8.6 (BETA, только режим VK Teams без капчи; нужен свой `wdtt-server`) | AmneziaWG / WireGuard на своём сервере |
| olcRTC / OpenFlux | Нужен свой сервер (`olcrtc srv` / `openflux --role exit`); BETA | См. docs/ECOSYSTEM.md |
| Обход DPI (ByeDPI) | Помогает не везде: зависит от провайдера; на включённом VPN подбор идёт через VPN | «Подобрать обход за меня» с отключённым VPN; своя стратегия |
| Telegram по WebSocket | Все платформы (iOS — с 0.7.20); прокси живёт, пока Hydra подключена; звонки (UDP) идут как обычно | ByeDPI или VPN на своём сервере |
