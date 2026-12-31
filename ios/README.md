# Hydra для iOS (состояние на 0.8.7-b)

Нативный клиент на SwiftUI с ядром sing-box в Network Extension — тот же подход, что у
официального клиента sing-box для Apple. Стратегия и почему не Kotlin Multiplatform сейчас —
[docs/MULTIPLATFORM.md](../docs/MULTIPLATFORM.md), фаза M2.

## Состав

| Каталог | Что внутри |
|---|---|
| `Packages/HydraKit` | Переносимая логика (только Foundation): модели, парсер ссылок и подписок, WireGuard/AmneziaWG `.conf`, конфиг sing-box, синхронизация подписок, резервная копия **в формате Android**, маска ключей, локация. Тесты — `swift test`. |
| `HydraTunnel` | Network Extension (`NEPacketTunnelProvider`): собирает конфиг из общего состояния в App Group и поднимает Libbox. ByeDPI, SpoofDPI (0.8.6), TG WS, olcRTC/OpenFlux и TrustTunnel работают внутри расширения; TrustTunnel использует dynamic VpnClientFramework → loopback SOCKS5 → sing-box; Slipstream (0.8.7) — статическую SlipstreamNative.xcframework тем же способом. geo-базы `.srs` — те же файлы, что в Android-ассетах. |
| `Hydra` | Приложение: Главная, Серверы, Профиль (аккаунт бота), Роутеры, Настройки; блокировка Face ID / кодом; фоновое автообновление подписок. |
| `HydraAWG` | Network Extension для AmneziaWG: WireGuardKit и amneziawg-go из `Vendor/amneziawg-apple` (свой Go-рантайм — отдельный процесс). |
| `HydraWidgets` | Виджет (экран «Домой» и экран блокировки: локация, статус, кнопка), кнопка Пункта управления (iOS 18). |
| `Shared` | Общий код приложения и виджета, локализации. |

Локализации **не правятся вручную**: `scripts/android-strings-to-ios.sh` собирает их из
`app/src/main/res/values*/strings*.xml` (5 языков) плюс `Shared/IOSStrings/*.strings`.

## Что есть и чего нет по сравнению с Android

| Android | iOS |
|---|---|
| sing-box: VLESS/REALITY, VMess, Trojan, SS, Hysteria2, TUIC, WireGuard | ✅ то же ядро и тот же конфиг (0.8.6: ядро — форк hiddify-sing-box; WireGuard — эндпоинт) |
| Протоколы и транспорты форка (0.8.6): Mieru, Psiphon, GooseRelay, SOAR, DNSTT, MasterDNS, MASQUE, WARP, Sudoku, ShadowTLS, BOND, CALL, TUNNEL; xhttp, mKCP, XDRIVE | ✅ логика перенесена в `HydraKit` (`HiddifyLinks.swift`, `HydraNodeLink.swift`); тесты пакета и `sing-box check` собранных конфигов пройдены на Windows, на устройстве не запускалось |
| Подписки: HWID, название/трафик/срок от панели, автообновление, синхронизация | ✅ (автообновление — BGAppRefreshTask) |
| Импорт: буфер, ссылка, QR камерой/с фото, `.conf`, deep-link | ✅ + импорт из файла |
| DNS, GeoIP по странам, фрагментация TLS, MTU, IPv6, профили маршрутизации | ✅ |
| Раздельное туннелирование по IP/доменам | ✅ |
| Kill Switch | ✅ `includeAllNetworks` |
| Обход DPI (ByeDPI), мастер подбора, правила, группы, цепочки, geo-базы (0.7.13) | ✅ ByeDPI — статической библиотекой `CiaDPI` внутри расширения; второй движок SpoofDPI (0.8.6) — в той же Go-сборке, что и ядро (пакет `hydraspoof`), тоже без подпроцесса; на устройстве не запускался |
| Маршрутизации, ByeDPI, Telegram по WebSocket | ✅ ByeDPI, SpoofDPI (0.8.6) и olcRTC/OpenFlux — in-process; TG WS поднимает независимые loopback SOCKS5 и MTProto listeners |
| TrustTunnel | ✅ in-process dynamic VpnClientFramework, AutoSetup SOCKS5 → sing-box; требуется проверка Network Extension на устройстве |
| Slipstream (0.8.7) | ⚠️ in-process статическая SlipstreamNative.xcframework (`SlipstreamRunner`) → sing-box SOCKS `127.0.0.1:10813`; в CI собирается, на устройстве не запускался; без библиотеки в сборке протокол скрыт |
| Автоподключение при запуске/загрузке, переподключение | ✅ правила On-Demand |
| Плитка в шторке, виджет, ярлыки | ✅ виджет, Пункт управления, «Команды» |
| Блокировка приложения, скрытие ключей | ✅ Face ID / Touch ID / код |
| Хотспот-прокси | ⚠️ собран, не проверен (слушатель в Network Extension) |
| Резервная копия | ⚠️ v1 совместима с Android в обе стороны; Android backup v2 на iOS пока не импортируется |
| Темы, 5 языков | ✅ (язык — в Настройках iOS для приложения) |
| Раздельное туннелирование по приложениям | ❌ iOS разрешает только через MDM |
| Xray Core | ❌ второй Go-рантайм в процессе расширения несовместим с Libbox; VLESS/REALITY/Vision работает через sing-box |
| olcRTC, OpenFlux | ✅ in-process через общую Go-сборку Libbox.xcframework, без подпроцессов |
| AmneziaWG 1.0 – 3.x | ✅ отдельное расширение на WireGuardKit из amneziawg-apple |
| SSTP / L2TP | ⏳ PPP-стек перенесён и покрыт RFC-тестами; транспорт MS-SSTP ждёт исправления и проверки на сервере (на Android он расходится со спецификацией) |
| Проверка и загрузка обновлений | ✅ раз в сутки; `.ipa` скачивается (SHA-256) и отдаётся в «Поделиться» — установка через AltStore/Sideloadly: iOS не даёт приложению поставить себя само |
| Аккаунт бота «Радар» (вход по коду, подписки, срок и трафик, приватный DNS) | ✅ токен в Keychain |
| Управление роутером (HydraVPN for Router) | ✅ вкладка «Роутеры», ссылка `hydravpn-router://` |

## Сборка

Нужен Mac с Xcode 16+ (CI: `.github/workflows/ios.yml`, собирает без подписи на каждом push).

```bash
# 1. Libbox.xcframework: форк hiddify-sing-box (версия — в desktop/build.gradle.kts) + olcRTC/OpenFlux + SpoofDPI (пакет hydraspoof) одной Go-сборкой.
#    Нужен Go 1.27.1 (ios/Bridge/go.mod); клон SpoofDPI с патчем scripts/spoofdpi-hydra.patch скрипт готовит сам в third_party/.
mkdir -p ios/Frameworks
bash ios/Bridge/build.sh "$PWD/ios/Frameworks"

# 2. TrustTunnel: pinned dynamic VpnClientFramework.xcframework (iOS + Simulator)
# Скрипт проверяет commit, собирает зависимости в локальном venv/Conan home и патчит SOCKS-адаптер.
bash scripts/build-trusttunnel-ios.sh

# 3. amneziawg-apple (коммит — AWG_APPLE_COMMIT в .github/workflows/ios.yml), нужен Go 1.26
git clone https://github.com/amnezia-vpn/amneziawg-apple ios/Vendor/amneziawg-apple
make -C ios/Vendor/amneziawg-apple/Sources/WireGuardKitGo PLATFORM_NAME=iphoneos ARCHS=arm64

# 4. Slipstream (0.8.7, необязательно): клиент v0.1.1 статической библиотекой SlipstreamNative.xcframework
#    (коммиты закреплены в скрипте). Без этого шага протокол в приложении скрыт.
bash scripts/build-slipstream-mobile.sh ios

# 5. Локализации и проект; HYDRA_SLIPSTREAM=1 подключает ios/project.slipstream.yml (линковка библиотеки в HydraTunnel)
bash scripts/android-strings-to-ios.sh
brew install xcodegen
# Pro (Hydra.xcodeproj, ru.gidravpn.hydra) и Lite (HydraLite.xcodeproj, ru.gidravpn.hydralite):
source scripts/ios-edition-env.sh pro && (cd ios && HYDRA_SLIPSTREAM=1 xcodegen generate && open Hydra.xcodeproj)
# source scripts/ios-edition-env.sh lite && (cd ios && HYDRA_SLIPSTREAM=1 xcodegen generate && open HydraLite.xcodeproj)
```

### Запуск на iPhone

Network Extension работает только с подписью разработчика, у которой есть entitlement
**Packet Tunnel** — это требует платного **Apple Developer Program** ($99 в год). Бесплатный
аккаунт Xcode такой entitlement не выдаёт. Дальше: указать свой Team ID в `project.yml`
(`DEVELOPMENT_TEAM`), зарегистрировать App Group и четыре bundle id для каждого издания:
Pro — `group.ru.gidravpn.hydra` и `ru.gidravpn.hydra` (`.tunnel`, `.awg`, `.widgets`),
Lite — `group.ru.gidravpn.hydralite` и `ru.gidravpn.hydralite` (`.tunnel`, `.awg`, `.widgets`),
собрать на устройство или выложить в TestFlight.

Неподписанные `.ipa` из CI (артефакты `hydra-ios-unsigned` и `hydra-lite-ios-unsigned`)
можно переподписать своим профилем; в релиз входят `Hydra-ios-<версия>-unsigned.ipa` и
`HydraLite-ios-<версия>-unsigned.ipa`. Pro и Lite используют разные App Group, подкаталоги
состояния и Keychain-префиксы, поэтому не перетирают настройки и подписки друг друга.

## Статус

Собирается в CI, тесты HydraKit проходят (пакет собирается и на Windows — Swift 6.4.3; см. `docs/versions/0.8.6.md`).
**На iPhone не запускался ни разу** — у проекта
пока нет аккаунта Apple Developer. Туннель написан по образцу официального клиента sing-box
под ту же версию libbox, но живой трафик через него не проверен.
