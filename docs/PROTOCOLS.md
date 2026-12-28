# Протоколы

## Семейство proxy (Xray / sing-box)

Клиент строит конфиг из `ServerProfile` и запускает нативное ядро поверх tun.

### VLESS
- Транспорт: `tcp` / `ws` / `grpc` / `http` / `httpupgrade`.
- Безопасность: `tls` / `reality` / `none`.
- REALITY: `pbk` (public key) и `sid` (short id) хранятся в `extra`.
- Flow: `xtls-rprx-vision`.
- Ссылка: `vless://uuid@host:port?type=ws&security=reality&pbk=...&sid=...&sni=...&flow=...&fp=chrome#name`

### VMess
- Ссылка: `vmess://<base64 JSON>` (поля `add/port/id/net/tls/host/path/aid/ps`).

### Trojan
- `trojan://password@host:port?sni=...&type=...#name`, обычно поверх TLS.

### Shadowsocks
- `ss://base64(method:password)@host:port#name` или полностью base64-вариант.
- Метод хранится в `extra.method` (например `aes-256-gcm`, `chacha20-ietf-poly1305`).

### Hysteria2 (QUIC)
- `hysteria2://password@host:port?sni=...&obfs=salamander&obfs-password=...#name`.
- Только sing-box.

### TUIC v5 (QUIC)
- `tuic://uuid:password@host:port?sni=...&congestion_control=bbr&alpn=h3#name`.
- Только sing-box.

### Протоколы и транспорты форка hiddify-sing-box (0.8.6)

Kotlin-часть (Android и ПК, кроме Classic для Windows 7) и её зеркало на Swift (`HiddifyLinks.swift` в
`ios/Packages/HydraKit`, iOS). Список — `HiddifyLinks.FORK_ONLY`, разбор и сборка ссылок — `HiddifyLinks.kt`.
Формы outbound сверены с `sing-box check` этого ядра — для обеих реализаций.

| Протокол | Ссылка | Ограничение ядра |
|---|---|---|
| Mieru | `mierus://user:pass@host:port?protocol=tcp&port=2000&protocol=udp&port=3000-3001&multiplexing=low` | несколько привязок портов — `server_port` в конфиг опускается |
| Psiphon | `psiphon://auto?region=jp&remote_server_list_url=…&…signature_public_key=…` | адреса в outbound нет; без списка серверов профиль не создаётся |
| WARP | `warp://<id>@auto?mode=wg\|awg\|masque` | при адресе `auto` включён сканер endpoint |
| MASQUE | `masque://host:443?privateKey=…&publicKey=…&ip=…/32` | обязателен блок `device` |
| GooseRelay | `gooserelay://<key>@host:443?script=id1,id2&sni=a,b` | обязателен ключ туннеля |
| SOAR / DNSTT / MasterDNS | `soar://domain?pk=…&resolvers=…`, `dnstt://domain?pubkey=…&resolver=…`, `masterdns://domain?key=…&resolvers=…` | нужны resolvers |
| Sudoku, ShadowTLS, BOND, CALL, TUNNEL | `hydra://node1/<base64url(JSON)>` — собственного формата ссылки нет | ShadowTLS не бывает конечной точкой |
| VLESS: xhttp, kcp, XDRIVE | `type=xhttp&mode=…&extra=…`, `type=kcp&mtu=…`, `type=xdrive&xdrive=…` | шифрование VLESS — `mlkem768x25519plus.…`, порядок sing-box |

Ключи query нечувствительны к регистру и к `_`/`-`. Время в ссылке (`max_rtt`, `timeout`) — число секунд или строка
Go-длительности (`500ms`). Общепринятой ссылки нет — профиль делится через `hydra://node1/`.

### Ссылки `hydra://`

Единый вход — `HydraLink.decode()`: `hydra://crypt1/…` — зашифрованный адрес подписки, `hydra://node1/…` — сервер целиком
(байтовый вектор зафиксирован тестами). Других внутренних префиксов обработчики импорта не знают.

### Про движки
- **sing-box** — в 0.8.6 это форк hiddify-sing-box (см. выше). Обслуживает tun сам (через
  `PlatformInterface.openTun`) и покрывает
  протоколы выше **и WireGuard** — рекомендуемый движок по умолчанию.
- **Xray-core** сам tun **не** обслуживает. Схема: `tun → sing-box (мост) →
  socks-inbound Xray`. Xray поднимается headless с локальным socks5
  (`127.0.0.1:10808`, `XrayConfigBuilder`), а роль моста берёт на себя сам
  sing-box — `SingBoxConfigBuilder.buildXrayBridge()` строит конфиг с
  единственным `socks`-outbound на этот же порт. Отдельный нативный tun2socks
  (`hev-socks5-tunnel`) не нужен — весь TUN/статистика/split tunneling по
  IP-доменам работают так же, как у обычного sing-box-соединения. Xray оставлен
  как опциональный движок для VLESS/VMess/Trojan/Shadowsocks (тумблер в
  Настройки → Туннель), нужен `libXray.aar` — см. `docs/BUILD.md`, раздел 2.2.
  **Важно**: Xray-core работает в **отдельном процессе** (`:xray`,
  `XrayEngineService`) И грузится изолированным `DexClassLoader`
  (`parent = null`, свой `classes.dex`) — libbox и libXray, собранные
  независимыми `gomobile bind`, несут несовместимую обвязку gobind
  (`go.Seq` и т.п. — у каждой свой `System.loadLibrary`, а JNI у gomobile
  жёстко привязан к исходному имени класса, переименование не работает);
  ни отдельного процесса, ни дедупа/переименования классов по отдельности
  недостаточно — только оба вместе (полный разбор пяти найденных по пути
  багов — docs/HANDOFF.md, «Честные оговорки»). `XrayCore` (главный
  процесс) и `XrayEngineService` (`:xray`) общаются через AIDL (`IXrayEngine`/
  `IXraySocketProtector`) — только `String`/`ParcelFileDescriptor`, без
  Go-типов через границу; protect() сокетов идёт в обратную сторону тем же
  путём. **Подтверждено на реальном устройстве** (OnePlus CPH2747): VLESS
  через Xray Core поднимается и передаёт трафик. Подробности и полная схема
  — docs/BUILD.md, раздел 2.2.

## WireGuard / AmneziaWG

### WireGuard (через sing-box)
- Импорт: `.conf` (секции `[Interface]`/`[Peer]`), ссылки `wireguard://<base64 конфига>`.
- Ключи в `extra` (`private_key`, `public_key`, `preshared_key`, `allowed_ips`,
  `local_address`, `mtu`, `dns`); endpoint → `address:port` профиля.
- sing-box-конфиг собирается в `SingBoxConfigBuilder` (outbound `wireguard`).

### AmneziaWG 1.0 / 1.5 / 2.0 / 3.x (отдельный движок amneziawg-go)
- Обфускация: **1.0/1.5** — `Jc, Jmin, Jmax, S1, S2, H1–H4` (мусорные пакеты);
  **2.0** — `I1–I5` (маркеры заголовков); **3.x** — параметры `AwgParams` (с 0.6.22). Версия профиля определяется автоматически
  при импорте (`extra.awg_version`).
- `WireGuardParser` разбирает оба варианта и ссылки `awg://<base64>`.
- `WireGuardConfigBuilder` собирает `.conf` и **uapi** (ключи base64 → hex).
- Запуск туннеля требует `libwg-go.so` (Android, `scripts/build-awg.sh`; docs/BUILD.md, раздел 2.3); на ПК подключение AmneziaWG пока не поддерживается, на iOS — отдельное расширение `HydraAWG` (WireGuardKit).

## Userspace-PPP: SSTP, L2TP, PPTP

Полный PPP-стек на Kotlin (`vpn/ppp`), без нативных .aar и без root.

### SSTP (MS-SSTP)
- PPP поверх TLS 1.2/1.3 поверх HTTPS (`SSTP_DUPLEX_POST /sra_{BA195780-…}/`).
- Аутентификация MS-CHAPv2 (взаимная, RFC 2759), опционально PAP.
- **Crypto-binding** (CALL_CONNECTED): Compound MAC = HMAC-SHA1/SHA256 от
  CMK (RFC 3079 GetMasterKey) — связывает PPP-аутентификацию и TLS-сессию.
- Проверка хэша сертификата сервера из ENC_INFO.
- Ссылка: `sstp://user:pass@host:port#name` (параметры `sni`, `allow_insecure`).

### L2TP (RFC 2661, без IPsec)
- Туннель по UDP: SCCRQ→SCCRP→SCCCN, сессия ICRQ→ICRP→ICCN,
  Ns/Nr + ZLB-подтверждения, опциональный tunnel-auth (MD5).
- Внутри — тот же PPP-стек; IP/DNS приходят по IPCP.
- **Без IPsec/ESP**: ESP недоступен в userspace (нужен IKE-демон и CAP_NET_ADMIN).
  Шифрование — только на уровне PPP; для защищённого канала используйте
  SSTP/WireGuard.
- Ссылка: `l2tp://user:pass@host:port#name` (параметр `tunnel_secret`).

### PPTP (0.7.19)
- Управляющее соединение TCP 1723 + данные PPP в **GRE** (IP-протокол 47, «улучшенный» GRE с номерами и подтверждениями) + **MPPE** 128 бит поверх MS-CHAPv2.
  Код общий для Android и ПК: `shared/.../vpn/pptp` (`PptpProtocol`, `Mppe`, `PptpClient`), PPP-часть (CCP/MPPE) - в `PppSession`.
- GRE требует raw-сокета. **Android:** `RootGreTransport` запускает от root `GreRelay` (`su -c app_process`), тот открывает `socket(AF_INET, SOCK_RAW, 47)`,
  помечает его сетью (SO_MARK = netId | 0x30000) и перекладывает кадры в приложение по локальному TCP (токен в первых 16 байтах). Без root - понятная ошибка.
- **Windows:** встроенный RAS (`WindowsPptp`): `Add-VpnConnection -TunnelType Pptp -EncryptionLevel Required` + `rasdial`; весь трафик ОС, ядра Hydra не участвуют.
- **iOS, Linux, macOS:** недоступно (расширение VPN iOS не умеет GRE; на Linux/macOS нет встроенного клиента).
- Небезопасен: MS-CHAPv2 и RC4 взламываются. Без согласованного MPPE данные не пускаются (`mppe=off` в ссылке отключает шифрование).

### Как PPP вливается в tun
- Туннель поднимается с адресом-заглушкой `172.19.0.1/28`; реальный IP
  приходит по IPCP. `TunBridge` делает симметричный NAT
  (исходящие: src 172.19.0.1 → назначенный IP; входящие: dst → 172.19.0.1)
  с инкрементальной коррекцией чек-сумм IPv4/TCP/UDP (RFC 1624).
- Транспортные сокеты выводятся из-под VPN-маршрутизации через
  `SocketGuard.protect()` — иначе петля маршрутизации.

## Ознакомительные движки (BETA)

### WDTT — WireGuard через TURN-релей ВК
- Исполняемый `libwdtt.so` (режим `-mode socks`, только VK Teams) → локальный
  SOCKS5 → sing-box → tun. Та же схема, что OpenFlux (`SocksBridgeCore`).
- На ПК — `wdtt`/`wdtt.exe` как подпроцесс-«sidecar» (`AppController.wdttSidecar`);
  на iOS (0.8.6) клиент собран библиотекой внутри расширения (мост `hydrawdtt`, порт 10812). См. docs/SERVICES.md и docs/ECOSYSTEM.md.

### olcRTC — TCP поверх WebRTC
- Исполняемый `libolcrtc.so` (режим `cnc`) → локальный SOCKS5 → sing-box → tun.
  Апстрим архивирован 14.09.2026. См. docs/SERVICES.md и docs/ECOSYSTEM.md.

### OpenFlux — TCP-туннель с транспортами (Yandex/MAX/Mail.ru/Cups)
- Исполняемый `libopenflux.so` (`--role client --inbound socks5`) → SOCKS5 → sing-box → tun. Ядро v0.17.1 (OpenFlux; Telemost — только так, под `--inbound=tun` апстрим его не пускает); ссылки — официальные
  `openflux://v1/…` (с 0.7.11, старые читаются). См. docs/ECOSYSTEM.md.

## Помощники без сервера: обход DPI и Telegram

Это не протоколы туннеля, а локальные SOCKS5-прокси на `127.0.0.1`; ими пользуются правила, группы и цепочки (`docs/ROUTING.md`).

### Обход DPI — ByeDPI (`ciadpi`)
- Режет и подделывает первые пакеты соединения по **стратегии** (строка аргументов ciadpi); порт 10880. Это не VPN: IP не скрывается.
- Профиль «Обход DPI» — ссылка `byedpi://?s=<стратегия, URL-кодированная>#<имя>` (tun/прокси → ByeDPI → интернет напрямую), либо выход `dpi`
  в правилах, группах и цепочках, либо «трафик напрямую через обход». Мастер подбора и настройки подбора — `docs/ROUTING.md`.
- С 0.8.6 второй движок — **SpoofDPI** (`spoofdpi`, Apache-2.0), на Android, ПК и iOS. Тот же профиль и та же ссылка с полем движка:
  `byedpi://?s=<стратегия>&e=spoofdpi#<имя>`; без `e=` — ByeDPI.

### Telegram по WebSocket (TG WS, 0.7.14)
- SOCKS5 на порту 10881; соединения к подсетям Telegram идут не TCP, а WebSocket поверх TLS 1.2 до `kws<N>.web.telegram.org/apiws`, номер ЦОД читается из
  MTProto-init клиента; прочий трафик проходит напрямую. Выход `tgws`, пресет «Telegram → WebSocket». Android и ПК (0.7.14), iOS (0.7.20).

## Лицензии встраиваемых компонентов
- **sing-box** — GPL-3.0.
- **Xray-core / libXray** — MPL-2.0.
- **wireguard-go / amneziawg-go** — MIT (форк wireguard-go).
- **ByeDPI** — MIT; **SpoofDPI** — Apache-2.0; **OpenFlux** — GPL-3.0; **olcRTC** — WTFPL; 60 стратегий и сайты проверки из ByeByeDPI — GPL-3.0.
- Из-за GPL-3.0 у sing-box итоговое приложение распространяется под **GPL-3.0**
  (полный список — `THIRD_PARTY_NOTICES.md`).
