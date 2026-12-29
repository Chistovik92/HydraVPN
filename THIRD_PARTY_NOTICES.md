# Third-Party Notices

Hydra распространяется под GPL-3.0 (см. [LICENSE](../LICENSE)). Ниже —
лицензии встраиваемых/поддерживаемых компонентов. **Важно:** бинарники
сторонних ядер (`.aar`/`.so`) НЕ распространяются в составе исходников —
каждый собирает их сам (docs/BUILD.md); при дистрибуции готовых APK
соблюдайте лицензии ниже.

## Нативные ядра (не в репозитории, собираются вручную)

| Компонент | Источник | Лицензия | Назначение |
|---|---|---|---|
| sing-box / libbox | github.com/hiddify/hiddify-sing-box (форк github.com/sagernet/sing-box, ветка `v5`) | **GPL-3.0** | ядро туннеля и протоколов (с 0.8.6; в Classic для Windows 7 — исходный SagerNet/sing-box 1.14.7, GPL-3.0) |
| Xray-core / libXray | github.com/XTLS/Xray-core | **MPL-2.0** | альтернативный движок (XTLS Vision) |
| amneziawg-go | github.com/amnezia-extensions/amneziawg-go | MIT (форк wireguard-go) | AmneziaWG 1.0/1.5/2.0 |
| wireguard-go | git.zx2c4.com/wireguard-go | MIT | референс WG-стека (входит в amneziawg-go) |
| hev-socks5-tunnel | github.com/heiyehack/hev-socks5-tunnel | MIT — сверьте upstream | tun2socks-мост для Xray/olcRTC |
| WDTT (beta, 0.8.6) | github.com/SpaceNeuroX/proxy-turn-vk-android (`go_client`, метка v1.5.0, коммит `3c5ccb6`) | **GPL-3.0** | WireGuard поверх TURN ВК; отдельный исполняемый файл (`libwdtt.so` на Android, `wdtt` на ПК), в код Hydra не линкуется. Собирается из исходников метки с патчем `scripts/wdtt-hydra.patch` (удалены режимы «Ссылки VK»/«Аккаунт VK» и автоматический решатель капчи); полный исходный текст = указанный коммит + патч. В пакете ПК рядом с бинарями — `LICENSE-wdtt` (GPL-3.0: источник, коммит, патч, полный текст лицензии) |
| olcRTC (beta) | github.com/openlibrecommunity/olcrtc | WTFPL (апстрим заархивирован) | TCP over WebRTC; Android — libolcrtc.so, ПК — собирается из закреплённого коммита |
| OpenFlux (beta) | github.com/p1neappleXpress/OpenFlux | GPL-3.0 | TCP-туннель с транспортами; Android — libopenflux.so, ПК — бинарь релиза v0.3.0 (SHA-256 закреплён) |
| TrustTunnel | github.com/TrustTunnel/TrustTunnel | **Apache-2.0** | эндпоинт-сервер trusttunnel_endpoint; протокол HTTPS (h2/h3) TCP/UDP/ICMP; AdGuard |
| TrustTunnelClient | github.com/TrustTunnel/TrustTunnelClient | **Apache-2.0** | pinned `trusttunnel_client` для Android/Desktop и in-process dynamic `VpnClientFramework` для iOS; SOCKS5-адаптер, физический interface binding, deeplink format; scripts/build-trusttunnel*.sh |
| Slipstream (0.8.6-b; в 0.8.7 — Windows x64, Android и iOS из исходников) | github.com/EndPositive/slipstream (коммит `397850b` = релиз v0.1.1), форк picoquic `EndPositive/slipstream-picoquic` (`2ee2ecd`), picotls (`5a4461d`) | **Apache-2.0** (slipstream, picoquic, picotls), компонент SPCDNS — **LGPL-3.0** | туннель поверх DNS на QUIC. В Linux x64/arm64 — готовый бинарник релиза апстрима без изменений (SHA-256 закреплён). В Windows x64 (0.8.7) — сборка Hydra из исходников того же релиза (`scripts/build-slipstream.sh`, правки — `scripts/slipstream-hydra.patch` и `scripts/slipstream-picoquic.patch`: совместимость с MSVC и переменная `SLIPSTREAM_LISTEN_ADDRESS`, слушатель только на `127.0.0.1`). В Android (обе редакции) — клиент, собранный из исходников под NDK (`scripts/build-slipstream-mobile.sh`, правки — `scripts/slipstream-hydra-mobile.patch`: слушатель только на `127.0.0.1`, остановка из другого потока, привязка сокета к интерфейсу, без `exit()`). В iOS (0.8.7) — та же сборка статической библиотекой (`ios/Frameworks/SlipstreamNative.xcframework`), обёртка `ios/SlipstreamNative`, клиент работает внутри расширения `HydraTunnel` (`SlipstreamRunner`). **Решение по LGPL-3.0 для iOS (29.12.2026): исходники + скрипт сборки.** SPCDNS входит в приложение iOS только статически (динамическую библиотеку в Network Extension грузить неоткуда), поэтому применяется п. 4(d) LGPL-3.0: вместе с каждым выпуском предоставляются «Minimal Corresponding Source» — исходники всех компонентов библиотеки в виде закреплённых коммитов (столбец «Источник» этой строки) с правкой `scripts/slipstream-hydra-mobile.patch` — и сценарий сборки `scripts/build-slipstream-mobile.sh ios`, который собирает из них `SlipstreamNative.xcframework`; «Corresponding Application Code» — исходники приложения того же выпуска (тег версии в репозитории проекта) и инструкция `ios/README.md`: библиотеку, пересобранную с изменениями, кладут в `ios/Frameworks/` и пересобирают проект (`HYDRA_SLIPSTREAM=1 xcodegen generate`). Объектные файлы приложения Hydra отдельно не распространяются: для перелинковки достаточно исходников и скрипта, приложение собирается из них целиком. Уведомление о библиотеке — тексты лицензий (`desktop/packaging/licenses/LICENSE-slipstream`: Apache-2.0 и LGPL-3.0 с пометкой о SPCDNS) вложены в бандл расширения (`HydraTunnel.appex/LICENSE-slipstream`). |
| microsocks (0.8.6-b) | github.com/rofl0r/microsocks | MIT | SOCKS5-цель сервера Slipstream на сервере пользователя; собирается на сервере из закреплённого коммита, в пакеты Hydra не входит |
| dnsproxy (0.8.7) | github.com/AdguardTeam/dnsproxy — релиз v0.87.1 (7 декабря 2026), коммит `ca821e3fcaf2f419712d7e23698ed66759dddc51` | **Apache-2.0** | Локальный DNS-прокси AdGuard — второй режим блокировки рекламы, «Полный фильтр (dnsproxy)»: работает на любом движке, кроме AmneziaWG, включая SSTP/L2TP/PPTP, где у sing-box нет места для `rule_set`. Собирается из исходников указанного коммита с патчем `scripts/dnsproxy-hydra.patch`: добавлен флаг `--filter-file <путь>` (многократный) — правила AdGuard DNS filter (`\|\|domain^`, `@@\|\|domain^`, `$important`, строки hosts) применяются внутри прокси до запроса к апстриму, домен и все его поддомены, исключения сильнее правил, `$important` сильнее исключений, заблокированные A/AAAA → `0.0.0.0`/`::`, файл перечитывается по SIGUSR1; без флага поведение не отличается от исходного. На Android (только `native`) — отдельный процесс `libdnsproxy.so` под UID приложения (4 ABI, NDK, `scripts/build-dnsproxy-mobile.sh`; суммы — `app/libs/dnsproxy/SHA256SUMS`), слушает только `127.0.0.1`, останавливается вместе с туннелем. На ПК — `dnsproxy`/`dnsproxy.exe` рядом с остальными клиентами (`scripts/build-dnsproxy.sh`, кросс-сборка для архивов Classic); в Desktop ни один движок этот режим пока не выбирает — все идут через sing-box с `rule_set`. В iOS не входит (там нет Go-бинарников). Полный исходный текст = указанный коммит + патч; текст лицензии — `desktop/packaging/licenses/LICENSE-dnsproxy` (в пакетах ПК рядом с бинарём) |
| Hiddify-Manager (0.8.6) | github.com/hiddify/Hiddify-Manager, пакет `hiddifypanel` 14.2.0 с PyPI | по лицензии апстрима | ставится на сервер пользователя из «Моих серверов» (SHA-256 закреплён); в пакеты Hydra не входит |
| AdGuard Home (0.8.7) | github.com/AdguardTeam/AdGuardHome, релиз v1.0.3 (`AdGuardHome_linux_{amd64,arm64}.tar.gz`) | **GPL-3.0** | DNS-сервер с блокировкой рекламы для «Моих серверов» (Hydra Pro и ПК): пользователь скачивает архив release с GitHub на свой сервер (SHA-256 обоих архивов закреплён в `ScriptPins`), Hydra распаковывает его и ставит штатной командой `AdGuardHome -s install`. Отдельная программа: работает на сервере пользователя как самостоятельная служба, с кодом Hydra не линкуется и в пакеты Hydra не входит. Исходники — по ссылке на репозиторий; текст лицензии — `LICENSE.txt` в архиве выпуска |

## ByeDPI и стратегии обхода DPI (0.7.13)

| Компонент | Лицензия | Где |
|---|---|---|
| ByeDPI (`ciadpi`, github.com/hufrea/byedpi, v0.17.3) | MIT | подпроцесс на Android/Windows/Linux/macOS; статическая библиотека `ios/Packages/CiaDPI` (исходники без изменений, кроме переименования `main` флагом компиляции) |
| SpoofDPI (github.com/xvzc/spoofdpi, v1.7.0) | Apache-2.0 | второй движок обхода DPI (0.8.6): из исходников метки с патчем `scripts/spoofdpi-hydra.patch`: подпроцесс на Android/ПК, внутри Network Extension на iOS. Патч: сборка без cgo (функции работы с сокетами разнесены по ОС, захват пакетов на macOS/Windows ARM64 заменён ошибкой) и вход `RunEmbedded` для работы сервера внутри процесса |
| zapret2 (`winws2.exe`, github.com/bol-van/zapret2, v1.0.9) | MIT (`docs/LICENSE.txt` архива релиза; копия — `LICENSE-zapret2.txt` в пакете) | обход DPI на уровне пакетов, только Windows 10+, вариант списка «Движок» вкладки «Обход DPI» (в стабильном 0.8.6; в пре-релизах 0.8.6-a и 0.8.6-a2 — отдельная вкладка). В пакет из архива релиза (SHA-256 закреплён) без изменений берутся `winws2.exe`, `cygwin1.dll`, `WinDivert.dll` + `.sys`, `lua/`, `files/fake/`. Вместе с ними распространяются (лицензии сверены с апстримом 06.12.2026): [WinDivert](https://github.com/basil00/WinDivert) (`WinDivert.dll`, `.sys`) — LGPL-3.0 или GPL-2.0 на выбор; `cygwin1.dll` (Cygwin, `winsup/COPYING.LIB`) — LGPL-3.0; LuaJIT (openresty/luajit2, в `winws2.exe` статически) — MIT. В пакете ПК рядом с бинарями (каталог `zapret2/`, 0.8.6-a): `NOTICE-WinDivert-Cygwin.txt` (уведомление и предложение исходников — written offer) и тексты `LGPL-3.0.txt`, `GPL-3.0.txt`, `GPL-2.0.txt` (исходники — `desktop/packaging/licenses`). Версии в архиве: WinDivert 2.2.2, `cygwin1.dll` 3.4.10-1.x86_64 (x64) и 3.3.6-1.i686 (x86); обе версии Cygwin — LGPL-3.0 (`winsup/COPYING.LIB` соответствующих меток, сверено 12.12.2026) |
| zapret (`winws.exe`, github.com/bol-van/zapret, v72.13) | MIT (`docs/LICENSE.txt` архива релиза; копия — `LICENSE-zapret.txt` в пакете) | второй движок обхода DPI на уровне пакетов (0.8.6-b2), только Windows 10+, вариант списка «Движок» вкладки «Обход DPI». В пакет из архива релиза `zapret-v72.13.zip` (SHA-256 закреплён) без изменений берутся `winws.exe`, `cygwin1.dll`, `WinDivert.dll` + `.sys`, `files/fake/`. `WinDivert64.sys`, `WinDivert32.sys` и обе `cygwin1.dll` побайтово совпадают с архивом zapret2 (сверено 19.12.2026), поэтому в каталоге `zapret/` лежат те же `NOTICE-WinDivert-Cygwin.txt`, `LGPL-3.0.txt`, `GPL-3.0.txt`, `GPL-2.0.txt`. tpws, mdig, ip2net и killall из архива Hydra не использует и не распространяет |
| Список из 60 стратегий и сайты проверки (ByeByeDPI, github.com/romanvht/ByeByeDPI) | GPL-3.0 (как Hydra) | `DpiStrategies.kt` / `DpiStrategies.swift` |
| Источники geo-баз: MetaCubeX/meta-rules-dat, SagerNet/sing-geoip и sing-geosite, runetfreedom/russia-v2ray-rules-dat, v2fly/geoip и domain-list-community | данные, скачиваются приложением у источников; сами файлы в репозиторий не входят (вшитые `.srs` — из meta-rules-dat) | `data/geo` |

## Библиотеки приложения (через Gradle/Maven)

| Компонент | Лицензия |
|---|---|
| Kotlin, Kotlin Coroutines | Apache-2.0 |
| Jetpack Compose / Material 3 | Apache-2.0 |
| AndroidX (core/lifecycle/navigation/activity) | Apache-2.0 |
| Room | Apache-2.0 |
| DataStore Preferences | Apache-2.0 |
| OkHttp | Apache-2.0 |
| kotlinx.serialization | Apache-2.0 |

## Графика (0.8.4-rc1)

| Компонент | Источник | Лицензия | Где |
|---|---|---|---|
| Twemoji — флаги стран 72x72 PNG, 251 файл, ~485 КБ | github.com/jdecked/twemoji, тег 15.1.0 | **CC-BY 4.0** | desktop/src/main/resources/flags/*.png — Windows не содержит шрифтовых флагов стран, а панели кладут эмодзи-флаги в имена серверов; атрибуция: Twemoji, Twitter/X и участники jdecked/twemoji |

## Формат шифрованных ссылок подписок (0.8.4-rc1)

| Компонент | Источник | Лицензия | Где |
|---|---|---|---|
| Идея и структура формата `hydra://crypt1/…` вдохновлены incy-link-encoder; код Hydra собственный, ключевые константы свои | github.com/INCY-DEV/incy-link-encoder | MIT | `shared/.../HydraCryptLink.kt`, `ios/Packages/HydraKit/Sources/HydraKit/HydraCryptLink.swift` |

## Спецификации, использованные при реализации

- RFC 1661 (PPP), RFC 1332 (IPCP), RFC 1878 (IPCP DNS-опции)
- RFC 1994 (CHAP), RFC 2759 (MS-CHAPv2), RFC 3078–3079 (MPPE/ключи — GetMasterKey)
- RFC 2661 (L2TP), RFC 1624 (инкрементальные чек-суммы), RFC 1320 (MD4)
- MS-SSTP (Microsoft Open Specifications) — SSTP framing и crypto-binding

Реализация PPP-стека (vpn/ppp) написана с нуля по этим открытым
спецификациям и не содержит стороннего кода.
