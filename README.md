# Hydra

**Мультипротокольный VPN-клиент** для Android, Windows, Linux, macOS и iOS. Один проект, один аккаунт
(бот «Радар» / Hydra VPN), одно управление — телефон, компьютер и домашний роутер.

- Пакет / appId: `ru.gidravpn.hydra` · Лицензия: **GPL-3.0**
- Сайт: https://gidravpn.ru · Telegram: https://t.me/+WWJFBZVhxBs4ZmNi
- Статус: последний стабильный выпуск — **0.8.6** (26.12.2026: Hiddify-Manager, все обходы DPI в одном месте, сервер WDTT, Slipstream; ему предшествовали пре-релизы 0.8.6-a, 0.8.6-a2 и 0.8.6-b) · [Пре-релизы](https://github.com/Chistovik92/HydraVPN/releases) · [CHANGELOG](CHANGELOG.md) · [Дорожная карта](docs/ROADMAP.md) · [Документация](docs/README.md)
- Следующая версия: **0.8.7** — опубликована альфа **0.8.7-a** (30.12.2026) и бета **0.8.7-b** (31.12.2026): Pro и Lite на всех мобильных и десктопных платформах, 100% переводов на 5 языков, обновлённые ядра и панели — см. «Что нового в 0.8.7-b» ниже.

> **⚠️ Windows: с версии 0.7.20 антивирус может ругаться.** Kaspersky блокирует установку и `Hydra.exe`, ссылаясь на поведенческий анализ
> (`PDM:Trojan.Win32.Generic`); другие антивирусы могут вести себя так же. Мы считаем это ложным срабатыванием: код открыт (GPL-3.0), SHA-256 файлов указан в релизе.
> Версия 0.7.15 и старше на тех же ПК не блокировалась; причину ищем (см. [план 0.7.21](docs/versions/0.7.21.md)). Пока что на время установки отключите защиту
> или добавьте папку `%LOCALAPPDATA%\Hydra` в исключения; ставьте файлы только из релиза на GitHub.

## Скачать

Каждый релиз публикуется только со всеми платформами сразу.

| Платформа | Файл в релизе |
|---|---|
| **Android 8+** (телефоны, планшеты, **Android TV / Google TV**) | `Hydra-full-<версия>-arm64-v8a.apk` — большинство; 32-битные: `…-armeabi-v7a.apk` (ARM) и `…-x86.apk` (Intel); `…-x86_64.apk` — Intel/AMD 64-бит и эмуляторы. `Hydra-stub-…apk` — без ядра, только для разработки |
| **Windows 10/11 x64** | `…-windows-x64.msi` / `.exe` (установщик) или `…-portable.zip` |
| **Linux x64 / arm64** | `.deb`, `.rpm`, `.AppImage`, `.tar.gz` |
| **Windows 7 SP1 и 32-бит (Hydra Classic)** | `…-windows-x86-classic.zip` (32-бит), `…-windows-x64-classic.zip` (Windows 7 x64): распаковать, запустить `Hydra.vbs`. Windows XP — не поддерживается, обходные пути в [docs/LEGACY.md](docs/LEGACY.md) |
| **Linux 32-бит (Hydra Classic)** | `…-linux-x86-classic.tar.gz`, `…-linux-armv7-classic.tar.gz` (Raspberry Pi OS 32-бит); нужна Java 11+ |
| **macOS 12+** | `…-macos-arm64.dmg` (Apple Silicon), `…-macos-x64.dmg` (Intel) |
| **iOS 17+** | `Hydra-ios-<версия>-unsigned.ipa` (Pro) и `HydraLite-ios-<версия>-unsigned.ipa` (Lite, с 0.8.7-b) — без подписи, ставится через переподпись (AltStore, Sideloadly) |

**Обновления** приложение скачивает само: кнопка «Обновить» грузит файл под вашу систему (SHA-256 из релиза
проверяется) и запускает установку: на Android — системный установщик, на ПК — установщик ОС, а **portable-версии (Windows ZIP, Linux tar.gz, macOS .app) заменяют свои файлы сами** и перезапускаются.
iOS не даёт приложению поставить себя само: оно скачивает `.ipa` и отдаёт его в «Поделиться».
**Windows, установка вручную:** сначала закройте Hydra (в трее — «Выход»), особенно если она запущена от администратора (режим TUN):
установщик без прав администратора не может заменить файлы такой Hydra. Если установка прервалась — запустите установщик ещё раз.

## Скриншоты

**Телефон** (Android, эмулятор; данные демонстрационные)

| Главная | Серверы и подписка | Профиль: аккаунт бота |
|:---:|:---:|:---:|
| <img src="docs/screenshots/phone-main.png" width="250"> | <img src="docs/screenshots/phone-servers.png" width="250"> | <img src="docs/screenshots/phone-profile.png" width="250"> |

| Настройки | Маршрутизация | Ядра (Туннель) | Раздельное туннелирование |
|:---:|:---:|:---:|:---:|
| <img src="docs/screenshots/phone-settings.png" width="200"> | <img src="docs/screenshots/phone-routing.png" width="200"> | <img src="docs/screenshots/phone-tunnel.png" width="200"> | <img src="docs/screenshots/phone-split.png" width="200"> |

| Темы: Ambient · Stealth · Material You (0.7.9) | Выбор темы и иконки |
|:---:|:---:|
| <img src="docs/screenshots/phone-themes.png" width="560"> | <img src="docs/screenshots/phone-theme.png" width="200"> |

**Компьютер** (Windows / Linux / macOS, один и тот же интерфейс; данные демонстрационные)

| Главная (подключено, аккаунт) | Серверы |
|:---:|:---:|
| <img src="docs/screenshots/desktop-home.png" width="420"> | <img src="docs/screenshots/desktop-servers.png" width="420"> |

| Роутеры: узлы, разделы | Подписки |
|:---:|:---:|
| <img src="docs/screenshots/desktop-routers.png" width="420"> | <img src="docs/screenshots/desktop-subscriptions.png" width="420"> |

| Маршруты | Настройки |
|:---:|:---:|
| <img src="docs/screenshots/desktop-routing.png" width="420"> | <img src="docs/screenshots/desktop-settings.png" width="420"> |

| Тема Monochrome Stealth | Тема AMOLED |
|:---:|:---:|
| <img src="docs/screenshots/desktop-home-stealth.png" width="420"> | <img src="docs/screenshots/desktop-home-amoled.png" width="420"> |

Hydra Classic (Windows 7 / 32-бит) — тот же набор экранов на Swing; iOS собирается только в macOS-CI, снимков с устройства пока нет.

> Снимки «Маршрутизация» и «Раздельное туннелирование» сняты до 0.7.14: теперь это вкладки одного раздела «Маршрутизация» (обновление снимков — в очереди, см. ROADMAP).

---

## Возможности

- 🎛 **Единый клиент** для нескольких семейств протоколов (что где доступно — таблица ниже):
  sing-box (VLESS/REALITY, VMess, Trojan, Shadowsocks, Hysteria2, TUIC, WireGuard), Xray, AmneziaWG 1.0–3.x,
  SSTP и L2TP (userspace-PPP на Kotlin, без root), olcRTC, OpenFlux и WDTT (BETA), протоколы Hiddify (AnyTLS, ShadowTLS,
  Mieru, Snell…); обход DPI — ByeDPI и SpoofDPI на всех платформах, zapret и zapret2 на Windows 10+.
- 🖥 **Мои серверы** (Android и ПК, с 0.8.0): свой VPS — по адресу и паролю/ключу SSH (отпечаток закрепляется, вход можно
  запомнить зашифрованно). На него из приложения ставится **AmneziaWG** (устройства, конфиг и QR, перезапуск, удаление) и
  **узел OpenFlux**; «Очистить сервер полностью» убирает всё, что ставила Hydra; тот же сервер виден со второго устройства.
- 🧩 **Панели на своём сервере** (с 0.8.1): «Установить 3x-ui» (рекомендуем), s-ui, x-ui, PasarGuard, Remnawave, Nexora,
  Hiddify-Manager или сервер WDTT — официальная версия, логин и пароль придумывает Hydra; у 3x-ui сразу подключение VLESS + gRPC +
  REALITY (маскировка vk.com / ya.ru / github.com) и **подписка** в «Серверах», пользователи 3x-ui — прямо в Hydra; «У меня уже есть
  панель» — подключить готовую 3x-ui по адресу и токену. Ноды для 3x-ui, PasarGuard, Remnawave, Nexora и Hiddify — второй свой сервер
  становится нодой панели («Установить ноду»). HTTPS сертификатом Let's Encrypt на IP, «Закрыть панель извне» (сайт — через защищённый
  туннель Hydra), вход в панель внутри приложения (Android), копия базы перед удалением. **Подключения с REALITY идут через ядро Xray** —
  новые серверы Xray (26.9.8+) не пускают sing-box.
- 🧪 **Участвовать в бета-тестировании** (с 0.8.0): в настройках обновлений — уровень «Релиз-кандидат» (`-rc`) или «Разработчик»
  (`-a`, `-b`, `-rc`); без него приходят только выпуски.
- 👤 **Аккаунт бота «Радар» (Hydra VPN)** — вход по одноразовому коду («VPN» → «Подключить приложение»):
  подписки, выданные в боте, заводятся сами и обновляются раз в 6 часов; смена ссылки у панели обновляет ту
  же подписку, выключенные в боте помечаются; на главном экране — срок и трафик. Токен хранится в Android
  Keystore / iOS Keychain / файле только для владельца на ПК. Для вошедших доступен приватный DNS Hydra VPN.
- 📡 **Управление роутером** [HydraVPN for Router](https://github.com/Chistovik92/HydraVPNforRouters)
  (OpenWrt, Keenetic, MikroTik): сопряжение по ссылке/QR с закреплением отпечатка TLS, статус, узлы и выбор
  узла, подписки («отправить на роутер» из Hydra), журнал, перезапуск. На ПК — ещё разделы (включить, править,
  добавить, удалить), подключение самого роутера к боту и диагностика.
- 📥 **Импорт**: подписки (base64/список) из панелей x-ui / 3x-ui / PasarGuard / Remnawave / Marzban, одиночные
  ссылки (`vless:// vmess:// trojan:// ss:// hysteria2:// tuic:// wireguard:// awg:// sstp:// l2tp://`), `.conf`
  WireGuard/AmneziaWG, QR (камера, фото), буфер обмена, deep-links; HWID для панелей.
- 🧭 **Маршрутизация** (0.7.13–0.7.14, [docs/ROUTING.md](docs/ROUTING.md)): один раздел с вкладками — **Приложения/Программы**
  (кто идёт через VPN и свой выход для приложения), **Сайты и IP**, **Обход DPI**, **Выходы**. Правила «приложение / домен / IP / страна /
  порт / протокол → выход» с «И»/«НЕ», группы выходов («авто» и «ручной»), цепочки «сервер через обход DPI или через другой сервер»,
  узлы на OpenFlux и olcRTC; выбор из выпадающих списков. DoH/DoT/UDP-DNS, фрагментация TLS, MTU, IPv6, **профили маршрутизации**
  («Дом», «Поездка»).
- 🛡 **Обход DPI без сервера** (ByeDPI, `ciadpi`): профиль «Обход DPI», трафик «напрямую» через обход, выход `dpi` в правилах. **Мастер подбора**
  стратегии (как в [ByeByeDPI](https://github.com/romanvht/ByeByeDPI), но с понятным итогом «открылось 11 из 12»): 60 готовых или свой список
  стратегий, списки доменов (Cloudflare, Discord, Googlevideo, соцсети, Telegram, YouTube… и свои), пауза, число запросов, параллельность,
  таймаут и SNI фейк-пакетов (0.7.15); найденную стратегию видно и копируется целиком. С 0.8.6 — уровни скана «Быстро / Стандартно /
  Принудительно», отдельные проверки TLS 1.2 и TLS 1.3, проверка подстановкой IP; второй движок — SpoofDPI, на Windows 10+ ещё
  пакетные zapret и zapret2 (перехват на уровне пакетов, от имени администратора). Все обходы DPI — в одном месте: «Маршруты» →
  «Обход DPI», движок выбирается из списка, подбор стратегий работает для каждого (0.8.6-b2).
- ✈️ **Telegram**: если не открывается даже через ByeDPI — **Telegram по WebSocket** (TG WS, 0.7.14), без своего сервера; кнопка **«Подключить Telegram к прокси»** (0.7.15) в настройках и на главном экране.
- 🌐 **Geo-базы** как динамический слой (0.7.13): источники MetaCubeX, SagerNet, runetfreedom (в т. ч. `ru-blocked`), v2fly, свои списки;
  автообновление, проверка файла, откат; пресет «Заблокированное в РФ → обход DPI».
- ✂️ **Раздельное туннелирование**: по приложениям (Android) или программам (ПК), по IP/доменам, по странам; пресет «Российские приложения напрямую».
- 🎨 **Темы и значки** (0.7.9, 0.7.14): Ambient · Stealth · AMOLED · Material You (Android); значок приложения — 4 варианта и на ПК, с обновлением
  ярлыков Windows/Linux.
- 🛡 **Безопасность**: Kill Switch, переподключение, блокировка приложения отпечатком/PIN/Face ID, скрытие
  ключей на экране.
- 📱 **Вне приложения**: плитка и виджет (Android), виджет и Пункт управления (iOS), трей, автозапуск и раздача
  в локальную сеть (ПК); Android TV и планшеты.
- 🔄 **Обновления прямо из приложения** (см. «Скачать»).
- 🌍 Интерфейс Android и iOS: русский, английский, украинский, персидский, китайский (ПК — русский, английский).

## Протоколы по платформам

| Протокол | Android | Windows / Linux / macOS | iOS |
|---|:---:|:---:|:---:|
| VLESS (+REALITY/Vision), VMess, Trojan, Shadowsocks, Hysteria2, TUIC, WireGuard (sing-box) | ✅ | ✅ | ✅ |
| Xray как второе ядро (не BETA) | ✅ | ✅ | — |
| AmneziaWG 1.0–3.x | ✅ | ✅ (0.8.7-a; Classic — —) | ✅ |
| SSTP, L2TP (без IPsec) | ✅ нужен тест на сервере | — | PPP-стек есть, транспорт ждёт проверки |
| WDTT (BETA, 0.8.6) | ✅ | ✅ нужен свой сервер (Classic — тоже) | — |
| Slipstream (туннель поверх DNS на QUIC, 0.8.6-b) | ✅ 0.8.7-a, живой сервер не проверялся | Windows — 0.8.7-a; Linux x64 / arm64 | ✅ 0.8.7-a, на устройстве не запускался |
| olcRTC, OpenFlux (BETA) | ✅ | ✅ нужен свой узел/сервер (Classic — кроме Windows 7) | ✅ внутри расширения VPN (с 0.7.10, проверено сборкой) |
| Обход DPI (ByeDPI) и мастер подбора | ✅ | ✅ (Classic — тоже) | ✅ внутри расширения VPN (вкладки и настройки подбора - с 0.7.20) |
| Telegram по WebSocket (TG WS), MTProto-прокси | ✅ | ✅ (Classic — тоже) | ✅ внутри расширения VPN (с 0.7.20, проверено сборкой) |
| PPTP (небезопасен) | ✅ только с root (GRE через `su`), нужен тест на сервере | ✅ только Windows (встроенный RAS) | — (нет GRE в расширении VPN) |

Подробности и ограничения — [docs/PROTOCOLS.md](docs/PROTOCOLS.md), сервисы — [docs/SERVICES.md](docs/SERVICES.md).

## Что нового в 0.8.7-b (бета, 31.12.2026)

Бета ветки 0.8.7, публикуется как пре-релиз; `versionCode = 101`. Что проверено на настоящих системах — в тексте релиза.

- **Pro и Lite на всех платформах.** На ПК `HydraLite-desktop-*` ставится рядом с `Hydra-desktop-*` (свои имя пакета,
  UpgradeCode, каталог данных, схема `hydralite://`, иконки и TUN). На iOS — два неподписанных IPA: `Hydra-ios-*` (Pro)
  и `HydraLite-ios-*` (свой bundle ID и App Group). На Android — как в 0.8.7-a. Lite не содержит «Моих серверов» и панелей.
- **100% перевода на `en`, `ru`, `uk`, `fa`, `zh`** во всех платформах: Android, ПК (язык выбирается в Настройках,
  переведены интерфейс, трей, диалоги и ZOLA-OS) и iOS (включая разрешения системы, Shortcuts и виджеты).
- **Обновлены ядра:** hiddify-sing-box `9b9a3c25`, Xray-core / libXray `26.12.31`, dnsproxy `0.87.2`,
  AmneziaWG-go `v3.1.20261221` / AmneziaWG-apple `v3.1.6`; панель 3x-ui `v3.13.5`.
- **Pro: «Свой AdGuard Home»** — домен, DNS-01 Cloudflare и сертификат Let's Encrypt.

## Что нового в 0.8.7-a (альфа, 30.12.2026)

Альфа ветки 0.8.7, публикуется как пре-релиз. Что проверено на настоящих системах, а что только собрано — `CHANGELOG` `[0.8.7-a]`.

- **Два издания Android.** **Hydra Pro** (`ru.gidravpn.hydra`) — всё, что было, включая «Мои серверы» и установку панелей;
  обновляется поверх 0.8.6 тем же ключом. **Hydra** (`ru.gidravpn.hydralite`) — только клиент, без панелей и «Моих серверов»;
  ставится рядом, подписана собственным ключом. Оба бесплатны, без лицензий и телеметрии. ПК и iOS — один продукт, как раньше.
- **AmneziaWG на ПК** (Windows, Linux, macOS): конфиги поколений 1.0, 2.0 и 3.x. **Slipstream** — на ПК в Windows, на Android и iOS (BETA).
- **«Блокировка рекламы»** (Android, ПК, iOS): отсекает запросы к доменам рекламы и трекеров внутри туннеля по списку AdGuard DNS filter
  (211 177 доменов, лежит в приложении); выключена по умолчанию. Отдельно — **пресеты AdGuard DNS** (сторонний сервис).
- **Панель AdGuard Home в «Моих серверах»** (Hydra Pro, ПК): DNS-сервер с блокировкой рекламы на своём сервере. **Домен панели и бесплатный
  сертификат Let's Encrypt** — для 3x-ui, s-ui, x-ui, PasarGuard, Remnawave, Nexora, Hiddify и AdGuard Home.
- **ZOLA-OS и отсылки MARVEL** (только тема Zola): кодовые имена узлов, живая консоль `[ZOLA-AI]`, «Две головы», «Hail Hydra», уровень допуска Щ.И.Т.;
  на ПК — терминал Золы (`/status`, `/clearance`, `/branch`, `/hydra`).
- **Исправлено:** зависание мастера подбора обхода DPI, импорт ссылок (один разбор для камеры, QR, «Поделиться», deep-link и буфера),
  восстановление копий на Android и iOS, подключение с неполным профилем (трафик уходил мимо туннеля), Telegram через WebSocket.

## Что нового в 0.8.6 (выпуск 26.12.2026)

Сверх стабильного 0.8.5:

- **Стабильный 0.8.6:** мастер подбора обхода DPI работает по правилам blockcheck (открыт только сайт, открывшийся во всех
  проверках; отдельный диагноз «DNS провайдера подменяет адреса»; параллельная проверка адресов), копии баз панелей снимаются
  без потерь, обновление на ПК ждёт медленный запуск новой версии до 60 секунд, zapret2 1.0.9. Подробно и что не проверено
  вживую — `CHANGELOG` `[0.8.6]`.
- **Все обходы DPI в одном месте:** «Маршруты» → «Обход DPI», движок (ByeDPI, SpoofDPI, zapret, zapret2) и готовые стратегии
  выбираются из списков; подбор стратегий работает и для пакетных движков. Отдельной вкладки «zapret2» больше нет.
- **Бета 0.8.6-b:** сервер WDTT в «Моих серверах» (своя звезда для qWDTT — по SSH, готовое подключение сразу в «Серверах»), Slipstream
  на ПК под Linux (клиент и установка сервера), ноды и копии Hiddify-Manager, выбор профиля домена сервера («Автоматически / Прямой / CDN /
  Ретранслятор / REALITY»), остаток логики blockcheck в мастере подбора обхода DPI (уровни скана, TLS 1.2/1.3, подстановка IP), исправлена
  установка Hiddify-Manager на настоящем сервере. Подробно и что не проверено вживую — `CHANGELOG` `[0.8.6-b]`.
- **Альфа 0.8.6-a2:** исправления по отзывам, панель Hiddify-Manager, ECH и Naive.
- **Альфа 0.8.6-a:** ядро hiddify-sing-box, протоколы Hiddify в ссылках и конфигах, второй движок обхода DPI (SpoofDPI), zapret2 на
  Windows 10+, клиент WDTT и вкладка «WDTT».

## Что было в ветке 0.8.2 (0.8.2-a … 0.8.2-rc2)

Альфа-сборки ветки `claude/0-8-2-alpha` выходят пре-релизами и приходят только уровню «Разработчик»; владельцем на VPS и телефоне
ещё не проверены. Сверх выпуска 0.8.1:

- **Кандидат 0.8.2-rc2:** Windows ставится поверх пре-релиза (версии MSI растут), Xray-core 26.10.21, пользователи s-ui и x-ui, подписка в один клик, восстановление базы панели, кнопка «Установить ноду», Remnawave 3.4.7 / PasarGuard 5.5.0 / s-ui 1.6.5, установщики панелей закреплены по SHA-256; исправлены первое подключение Remnawave и остаток службы PasarGuard. Что перенесено в rc3 — [docs/versions/0.8.2.md](docs/versions/0.8.2.md).
- **Кандидат 0.8.2-rc1:** Xray-core 26.10.17, OpenFlux 0.13.0; аудит устойчивости (параллельные подключения на Android, потеря
  настроек и входа при сбоях чтения, остановка ядер и системный прокси на ПК, обязательная копия базы панели перед удалением);
  на ПК — «Настройки → Управление с клавиатуры» (Пробел больше не переключает VPN сам).
- **Бета 0.8.2-b:** Xray-core 26.10.10, OpenFlux 0.7.3 (Telemost, Avito), AmneziaWG 3.1.20260828; sing-box снова подключается по REALITY
  к новым серверам Xray (Android, iOS); **интернет больше не пропадает при смене сети** на подключениях через Xray; обычный WireGuard на
  Android — быстрым ядром AmneziaWG.
- **Ноды панелей** (0.8.2-a4): «Ноды» → «Добавить ноду» на карточке 3x-ui, PasarGuard или Remnawave — второй свой сервер становится
  нодой, Hydra ставит на него всё нужное, порты ноды открыты только для главного сервера, подключения через ноду — в «Серверах».
- **PasarGuard и Remnawave** (0.8.2-a3): установка из Hydra (Docker), сайт панели только через туннель Hydra, создание подключений.
- **Любые подключения в панелях** (0.8.2-a2): 3x-ui — VLESS (gRPC / XHTTP / TCP + REALITY), Trojan + REALITY, VMess, Shadowsocks 2022,
  WireGuard, **AmneziaWG**, Hysteria 2, TUIC; x-ui и s-ui — свои наборы.
- **Сайт панели внутри Hydra на ПК** и подстановка логина и пароля в форму входа (Android и ПК); кнопка «Мой сервер и панели» на экране «Серверы» ПК.
- Видно, **каким ядром идёт подключение** («Xray (REALITY)» / «sing-box»), и предупреждение, если REALITY пойдёт через sing-box.
- Исправлено: **TG WS** снова работает; **обновление на Windows без прав администратора** больше не теряет Hydra, запущенную от администратора.

Стабильный **0.8.2** выпущен (31.10.2026) — весь объём rc3 плюс инструкция пользователя ([USER-GUIDE](docs/USER-GUIDE.md)).
Дальше — живые проверки уже на выпущенной версии, найденное чинится без ломающих изменений — [docs/versions/0.8.2.md](docs/versions/0.8.2.md).

## Быстрый старт (сборка)

```bash
git clone https://github.com/Chistovik92/HydraVPN.git
cd HydraVPN
gradle wrapper --gradle-version 8.9             # один раз
./gradlew :app:assembleProStubDebug              # Android без ядер (симуляция), для разработки интерфейса
./gradlew :desktop:run                          # ПК (скачает ядро sing-box с проверкой SHA-256)
./gradlew :app:testProStubDebugUnitTest :desktop:test
```

С 0.8.7 Android-приложение — два издания: **Hydra-Pro** (`pro`, `ru.gidravpn.hydra` — «Мои серверы» и установка панелей)
и **Hydra** (`lite`, `ru.gidravpn.hydralite` — только клиент, ставится рядом). Задачи Gradle включают издание и движок:
`assembleProStubDebug`, `assembleLiteStubDebug`, `assembleProNativeRelease`, `assembleLiteNativeRelease`.

Реальные Android-туннели: положите `libbox.aar` (и при желании `libXray`, AmneziaWG, olcRTC) в `app/libs/`
([docs/BUILD.md](docs/BUILD.md)), затем `./gradlew :app:assembleProNativeRelease`. iOS собирается на macOS
([ios/README.md](ios/README.md)). Релиз всех платформ — `scripts/release.sh`.

Приватный DNS для вошедших через бота — секрет сборки: свойство Gradle `hydraPrivateDns` или переменная окружения
`HYDRA_PRIVATE_DNS` (в CI — секрет репозитория); без него пункт скрыт. Так же в сборку передаётся домен CfProxy для
«Telegram через WebSocket»: `hydraTgWsCfDomain` / `HYDRA_TGWS_CF_DOMAIN`; в исходниках его нет, без него режим
выключен, пока пользователь не впишет домен ([docs/ROUTING.md](docs/ROUTING.md)).

> `gradle-wrapper.jar` в репозиторий не кладётся (бинарник) — CI генерирует его сам, локально: `gradle wrapper`.

## Архитектура (кратко)

```
HydraVPN/
├── app/       Android (Compose): UI → MainViewModel → репозитории (Room, DataStore) → HydraVpnService → VpnCore
│              (SingBoxCore, XrayCore, AmneziaWgCore, SstpCore/L2tpCore, OlcRtc/OpenFlux, NoopCore для stub)
├── shared/    Kotlin Multiplatform: модели, парсеры ссылок, билдеры конфигов sing-box/Xray, PPP-протокол, «Мои серверы» и панели (servers),
│              маршрутизация (data/routing), обход DPI (data/dpi), Telegram по WebSocket (data/tgws), geo-базы (data/geo),
│              клиент роутера (router), клиент бота (bot), поиск и загрузка обновлений (update)
├── desktop/   Compose Desktop (Windows/Linux/macOS): sing-box и Xray процессами, TUN/прокси, kill switch
└── ios/       SwiftUI + Network Extension (Libbox), AmneziaWG-расширение, виджеты; общая логика — Packages/HydraKit
```

Подробно — [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), [docs/MULTIPLATFORM.md](docs/MULTIPLATFORM.md).
Состояние работ и что осталось — [docs/HANDOFF.md](docs/HANDOFF.md) и [docs/ROADMAP.md](docs/ROADMAP.md).

## Документация

- [docs/USER-GUIDE.md](docs/USER-GUIDE.md) — **инструкция пользователя**: установка, подключение, серверы, панели, маршрутизация
- [docs/PROTOCOLS.md](docs/PROTOCOLS.md) — протоколы, форматы ссылок, ограничения
- [docs/ROUTING.md](docs/ROUTING.md) — маршрутизация, обход DPI (ByeDPI), подбор стратегий, Telegram по WebSocket, geo-базы
- [docs/SERVICES.md](docs/SERVICES.md) — сервисы и интеграции (SoftEther, WDTT, olcRTC)
- [docs/PANELS.md](docs/PANELS.md) — панели: подписки, установка из Hydra, подключения, ноды
- [docs/versions/](docs/versions/README.md) — заметки к каждой версии (что вошло, как проверено, планы)
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) · [docs/MULTIPLATFORM.md](docs/MULTIPLATFORM.md) — устройство проекта
- [docs/BUILD.md](docs/BUILD.md) — сборка ядер и приложений · [docs/DISTRIBUTION.md](docs/DISTRIBUTION.md) — распространение
- [docs/SECURITY.md](docs/SECURITY.md) — политика безопасности · [docs/CONTRIBUTING.md](docs/CONTRIBUTING.md) — как контрибьютить
- [docs/ECOSYSTEM.md](docs/ECOSYSTEM.md) — olcRTC / OpenFlux / snolc / AmneziaWG: апстримы, статус, клиенты
- [docs/HANDOFF_ROUTERS.md](docs/HANDOFF_ROUTERS.md) — управление роутером: контракт API и что проверено
- [desktop/README.md](desktop/README.md) · [ios/README.md](ios/README.md) — клиенты для ПК и iOS
- [CHANGELOG.md](CHANGELOG.md) — детальный лог 0.1.0 → 0.8.6
- [docs/HISTORY.md](docs/HISTORY.md) — хронология версий с датами и коммитами, журнал идей
- [docs/LEGACY.md](docs/LEGACY.md) — 32-битные и старые системы: Android x86/TV, Hydra Classic (Windows 7, 32-бит), Windows XP

## Лицензия

GPL-3.0 — см. [LICENSE](LICENSE) и [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
Компоненты: sing-box (GPL-3.0), Xray-core (MPL-2.0), amneziawg-go/wireguard-go (MIT),
hev-socks5-tunnel (MIT), ByeDPI (MIT), SpoofDPI (Apache-2.0), zapret и zapret2 (MIT, только ПК на Windows 10+), OpenFlux (GPL-3.0), olcRTC (WTFPL),
Slipstream (Apache-2.0, с компонентом SPCDNS под LGPL-3.0), microsocks (MIT); 60 стратегий и сайты проверки — из ByeByeDPI (GPL-3.0);
Бинарники ядер не распространяются в составе репозитория.

## Дисклеймер

Инструмент для доступа к **собственным** VPN-серверам и обхода сетевых
ограничений в законных целях. Соблюдайте законодательство своей юрисдикции.
