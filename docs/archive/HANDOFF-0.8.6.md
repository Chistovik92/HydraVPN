# 0.8.6-a — передача контекста (архив; 0.8.6 выпущен 26.12.2026)

> **Архивный документ:** написан по состоянию на `0.8.6-a` (07–13.12.2026), перенесён в `docs/archive/` 29.12.2026. Стабильный **0.8.6** выпущен 26.12.2026
> (`v0.8.6` → `6e50b03`, versionCode 99, 33 ассета); текущее состояние — `CHANGELOG.md` `[0.8.6]`,
> `docs/HANDOFF.md`, `docs/versions/0.8.6.md`. План дальнейшей работы — `docs/versions/0.8.7.md`. Пути внутри — от корня репозитория.
> Актуальное — в [`../README.md`](../README.md).

Дата: 07.12.2026 (ночь). Обновлено 13.12.2026: `0.8.6-a` опубликована. Ветка `claude/0-8-6`, worktree `E:\Git\HydraVPN\.claude\worktrees\0-8-6` (удалена после выпуска).

**0.8.6-a2 (13.12.2026):** версии выставлены (Android `versionCode 97`, `versionName 0.8.6-a2`; iOS `97` / `0.8.6-a2`;
ПК берёт версию из Android). Внесены исправления по отзывам (очистка PPTP, пинг каскадов, смена режима в TUN, двойные
ярлыки Linux), номер вселенной «TIMELINE» для каждого сервера (`shared/…/model/MarvelTimeline.kt`, копия на Swift в
`HydraKit/MarvelTimeline.swift`) и «Щелчок» (`desktop/…/ui/SnapOverlay.kt`, `SnapHost.kt`, `core/Uninstall.kt`,
запуск `Hydra --uninstall`; Linux-пакет получает второй `hydra-vpn-uninstall.desktop`). Состав — `CHANGELOG` `[0.8.6-a2]`. Дополнительно (13.12.2026): панель Hiddify-Manager (`servers/HiddifyPanel.kt`, `PanelKind.HIDDIFY`,
только Ubuntu 22+), ECH и Naive (`Protocol.NAIVE`, тег ядра `with_naive_outbound` в трёх скриптах сборки), профиль домена сервера
(`model/DomainProfile.kt`). В `0.8.6-b`: Slipstream (`docs/versions/0.8.6-slipstream.md`), панель WDTT (`docs/versions/0.8.6-wdtt-panel.md`).
Не проверено вживую: анимация и удаление на реальных установках, Sympli, установка iOS на устройство (сборка и тесты iOS проходят в CI с `c1ac483`).
WDTT-панель по-прежнему ждёт ответов. Выпуск `0.8.6-a2` 13.12.2026 четыре раза останавливался на ошибках в новых тестах Swift
(см. `EchNaiveTests.swift`): проверяйте изменения в `ios/**` коротким прогоном `ios.yml`, а не полным `release.yml`.
Памятка выпуска 0.8.6-a (итог, как шёл выпуск, что проверено и что нет): `docs/MEMORY-0.8.6-a.md`.

**0.8.6-b (17–18.12.2026):** версии выставлены (Android `versionCode 98`, `versionName 0.8.6-b`; iOS `98` / `0.8.6-b`).
Весь план 0.8.6: панель WDTT (`servers/WdttServerPanel.kt`, решения — `docs/versions/0.8.6-wdtt-panel.md`; живая установка
проверена), Slipstream (`SlipstreamServerPanel.kt`, `desktop/…/core/SlipstreamSidecar.kt`; из приложения вживую не запускался),
ноды и копии Hiddify-Manager (`PanelNodes.kt`, `PanelBackups.kt`; вживую не проверялись), уровни скана и подстановка IP в мастере
подбора (`data/dpi`), исправление установки Hiddify-Manager (проверено живым тестом `HiddifyLiveTest`).
Что не проверено вживую — `CHANGELOG` `[0.8.6-b]`; состояние — `docs/MEMORY-0.8.6-b.md`. Тег `v0.8.6-b` нужно перенести на финальный коммит.
Ниже в этом файле разделы «Где мы» и «Что осталось» относятся к моменту после 0.8.6-a и частично устарели.
План выпуска и список «не реализовано»: `docs/versions/0.8.6.md` (раздел «Не реализовано на 12.12.2026 (делится между альфами)»).
Памятка выпуска 0.8.6-a (итог, как шёл выпуск, что проверено и что нет): `docs/MEMORY-0.8.6-a.md`.

## Где мы

- HEAD = `origin/claude/0-8-6` = `b3f3ef9` (на момент 0.8.6-a). **`0.8.6-a` опубликована 13.12.2026** (тег `v0.8.6-a` → `b3f3ef9`, 29 ассетов,
  пре-релиз, не «последний»; как шёл выпуск — `docs/versions/0.8.6.md`, «Статус 13.12.2026»). Следующий выпуск — `0.8.6-a2`.
- Последние коммиты: `b3f3ef9` (проверка Windows-пакета без `unzip`, исправление `release.yml`), `486edf7` (тексты релиза),
  `20e3ee3`/`692c8dd` (сборка iOS), `cb6176b` (Classic: стоковый sing-box 1.14.7), `5966a56` (лицензии в пакетах ПК),
  `b32aca6` (правило нескольких альф); ранее — `482e03a` (ядро), `ff0e6cb`/`573586c` (протоколы форка, Kotlin + Swift),
  `086d6fb`/`048c3f0` (DPI: SpoofDPI), `5671f9c` (zapret2), `547d02a` (клиент WDTT), `d13ac7b` (WDTT как библиотека + мост iOS),
  `4a82a88` (вкладка WDTT на всех платформах, порт WDTT на iOS), `0350468` (iOS CI: патчи srtp/v5).
- Версии уже выставлены: Android `versionCode 96`, `versionName 0.8.6-a`; iOS `0.8.6-a` / `96`.
- Права владельца: полные. Коммит и push — напрямую, без запроса подтверждения (указание владельца 12.12.2026; `AGENTS.md`).
  Владелец 12.12.2026: «давай выпустим 0.8.6-a, доведи до полной сборки пре-релиза».
- Постоянное указание: «продолжай по плану и при нахождении ошибок — правь их». Свои ошибки записывать в Git (это указание).

## Сделано в 0.8.6

1. Ядро — форк hiddify/hiddify-sing-box `8bbc71e` (ветка v5) на всех платформах; Windows 7 Classic — стоковый sing-box 1.14.7.
2. Протоколы форка в ссылках/конфигах: Kotlin (`HiddifyLinks.kt`) и Swift (`HiddifyLinks.swift`, пакет `ios/Packages/HydraKit`).
3. Мастер обхода DPI — логика blockcheck2 (редирект, подмена DNS, блокировка по IP, скан TTL).
4. Движки DPI: ByeDPI (был), SpoofDPI 1.7.0 (второй, все платформы, на iOS в процессе расширения), zapret2/winws2 (Windows 10+;
   0.8.6-b2 — второй пакетный движок zapret/`winws` v72.13, оба в списке «Движок» вкладки «Обход DPI», подбор стратегий для всех четырёх).
5. WDTT/qWDTT: клиент SpaceNeuroX v1.5.0 + `scripts/wdtt-hydra.patch`, только VK Teams без капчи; Android/ПК — подпроцесс SOCKS5 → sing-box; iOS — мост `hydrawdtt` в Libbox.xcframework (порт 10812).
6. Вкладка «WDTT» на Android (6-я в навигации), ПК (Compose + Classic) и iOS.
7. (12.12.2026) Лицензии в пакеты ПК и Classic (`desktop/packaging/licenses/`, `LicenseFilesTest`), архив zapret2 в `deps`,
   переводы uk (75 строк), zh-rCN (92), fa (84) + перегенерация строк iOS, релизные тексты (`CHANGELOG` `[0.8.6-a]`,
   `docs/HISTORY.md`, `docs/ROADMAP.md`, `docs/versions/README.md`, `fastlane/…/changelogs/96.txt`).
8. (12.12.2026) iOS CI: конфликт pion/webrtc v4 с pion/srtp v5 решён патчами `scripts/ios-*-srtp-v5.patch` (коммит `0350468`).

## Что осталось после 0.8.6-a (коротко; подробно — в плане)

1. ~~Панель WDTT~~ — перенесена в `0.8.6-a2` (в `0.8.6-a` не успела; карта реализации и открытые вопросы — в плане, пункт 2).
2. ~~Панель Hiddify-Manager: установка и ноды~~ — сделано в `0.8.6-a2` / `0.8.6-b` (код есть, живые проверки нод — в `0.8.7`).
3. ~~Лицензии в пакеты~~ — сделано.
4. ~~Опубликовать архив zapret2 в зеркале `deps`~~ — сделано.
5. ~~Переводы~~ — сделано.
6. ~~Релизные тексты~~ — сделаны (включая `docs/ECOSYSTEM.md`: WDTT, SpoofDPI, zapret2).
7. ~~Локальные сборки (APK, пакеты ПК/Classic) и CI~~ — сделаны: `desktop.yml`, `ios.yml` и полный конвейер `release.yml` зелёные.
8. Живые проверки за владельцем: туннель на устройстве, WDTT до настоящего сервера, zapret2 (нужен администратор), SpoofDPI против провайдера, панели на VPS.
9. ~~Профили доменов (Direct/CDN/Relay), Naive, ECH, Slipstream~~ — сделано в `0.8.6-a2` / `0.8.6-b`.

Порядок для `0.8.6-a2` тот же: локальные сборки → CI (`desktop.yml` запускается вручную: `gh workflow run desktop.yml --ref <ветка>`) → коммит и push → `./scripts/release.sh`.

## Как работать на этой машине

- Оболочка PowerShell. Bash-скрипты — файлом через Git Bash. Кириллицу в файлы — только инструментами `write`/`edit`; аргументы `gh` — ASCII; коммит — `git commit -F <файл>`.
- Gradle: `& "C:\Program Files\Git\bin\bash.exe" "C:\Users\Chist\AppData\Local\Temp\opencode\hydra-086-gradle.sh" <tasks> --offline` (JDK 17 внутри).
- Push без окна диспетчера учётных данных: `& "C:\Program Files\Git\bin\bash.exe" "C:\Users\Chist\AppData\Local\Temp\opencode\hydra-086-push-only.sh"` (строки «NativeCommandError» в выводе — это stderr Git, смотреть `PUSH_EXIT=`).
- **Swift есть**: `C:\Users\Chist\AppData\Local\Programs\Swift\Toolchains\6.4.3+Asserts` (6.4.3). Пакет HydraKit собирается и тестируется на Windows:
  `& "C:\Users\Chist\AppData\Local\Temp\opencode\hydra-086-swift-build.ps1" -Test` (ставит окружение MSVC, scratch вне репозитория, печатает только ошибки; полный лог — `%LOCALAPPDATA%\Temp\opencode\swift-build\last.log`).
  Приложение/расширения iOS (SwiftUI, NetworkExtension) на Windows не собираются — синтаксис: `hydra-086-swift-parse.ps1 <files>` (`swiftc -parse`), остальное — CI.
  Запускать `swift test` напрямую нельзя: без окружения падает линковка и оставляет `.build/` в каталоге пакета (теперь в `ios/.gitignore`).
- Строки iOS: `./scripts/android-strings-to-ios.sh` (Perl из Git Bash), источник — `app/src/main/res/values*/strings*.xml`.
- Проверка байтов перед коммитом: `python C:\Users\Chist\AppData\Local\Temp\opencode\hydra_086_precommit_check.py <worktree>`.
- Upstream WDTT (клон @`3c5ccb6`): `C:\Users\Chist\AppData\Local\Temp\opencode\scratch\wdtt-upstream\` (там `app/src/main/assets/deploy.sh`, `server/*.go`).
- Go-пути `replace` на Windows — с `C:/…`; `gh --jq` с пробелами в PowerShell рвётся.
- Релиз: Git Bash, `export JAVA_HOME='C:/Users/Chist/.jdks/jdk-17.0.20+8' && ./scripts/release.sh --yes --no-wait`.
- Повтор выпуска, пока релиз остаётся черновиком: та же команда с `--reissue-draft-tag` — переносит тег на новый коммит и заново заливает APK.
  Опубликованный релиз скрипт не меняет. Если упала одна задача из-за сети (резолв плагинов Gradle, issue #58), хватает
  `gh run rerun <id> --failed`. `gh run view <id> --json jobs` показывает только первые 15 задач; полный список —
  `gh api "repos/Chistovik92/HydraVPN/actions/runs/<id>/jobs?per_page=100"`.

## Точки входа для следующего блока (панель WDTT)

- Модель «Мои серверы»: `shared/.../data/servers/{MyServer.kt, MyServersManager.kt, MyServerService.kt, Installer.kt, OpenFluxNode.kt, AwgBundleLoader.kt}`.
- Решение (принято): панель — не боковой проект, upstream активен, `wdtt-server` не зависит от sing-box. Схема как у остальных: SSH, загрузка `Hydra-wdtt-server-<arch>` + sha из релизного CI Hydra, закреплённый `deploy.sh`, секреты `/tmp/wdtt-main.password`, `/tmp/wdtt-admin.token`, разбор `WDTT_ADMIN_PIN|sha256/<pin>`, импорт `qwdtt://config`, admin-API `/admin/passwords`.
- Порты сервера: DTLS 56000/udp, WG 56001/udp, admin 56002.

## Мои ошибки (записано по указанию владельца)

1. В сводке заявил, что на машине нет Swift — неверно, инструмент 6.4.3 установлен; из-за этого iOS-код блока WDTT ушёл в `4a82a88` без сборки.
2. `ios/Packages/HydraKit/Sources/HydraKit/WdttLink.swift:192` — ошибка компиляции (`?.intValue.flatMap { }` парсится как `intValue.flatMap`), найдена только настоящей сборкой; исправлено следующим коммитом.
3. `WdttLink.splitPeer` отклонял IPv6 в скобках без порта (`peer=[2001:db8::1]`), найдено тестом; исправлено.
4. Ожидание в `WdttTests.testBuildIsInverseOfQuery` было неверным (ожидал `dk=` без кодирования `=` и `:` в peer без `%3A`). Первая правка пошла не туда (убрал padding у `dk`), после сверки с `WdttLink.kt` (Kotlin) ожидание приведено к фактическому поведению обеих реализаций: `:` → `%3A`, `=` → `%3D`.
5. Первый запуск `swift test` напрямую оставил в репозитории неотслеживаемый `ios/Packages/HydraKit/.build/` — добавлен в `ios/.gitignore`.
6. Ошибки компиляции вкладки WDTT до коммита: `Icons.Default.Cloud` (нет такого), нет `import …fillMaxSize`, `getString` вне контекста в `MainViewModel`; в `WdttPanel.kt` — лишний `guestCheck`; опечатка «creds» в комментарии. Все пойманы компилятором до push.
7. Документы до этого коммита утверждали, что WDTT на iOS недоступен (`docs/HANDOFF.md`, план) — устарело, исправлено.
8. (13.12.2026) В `5966a56` две команды в `release.yml` (`publish`, шаг «Проверить полный состав релиза») склеились в одну строку
   (`tt=…            unzip -p … > "$tt"`). Проверка синтаксиса это не ловит: при `set -u` шаг упал бы на `$tt` уже после
   загрузки файлов в релиз. Найдено при разборе первого упавшего прогона, исправлено в `b3f3ef9`.
9. (13.12.2026) Моя проверочная заготовка тела релиза (`hydra_086_verify_release.py`) показывала FAIL для верного текста: в ней был
   невозможный порог кириллицы (3000 знаков при фактических 1434) и эталон с лишним обратным слешем. Заготовка исправлена,
   текст релиза на GitHub сверен посимвольно.

## Непроверенное (не выдавать за проверенное)

Живой туннель WDTT, запуск приложений iOS на устройстве (в CI они собраны и проверены по составу, но не запускались), память iOS при многих потоках, экраны вкладки WDTT глазами, `winws2` вживую, обход DPI реального провайдера, панели на VPS, живая работа артефактов 0.8.6-a руками (APK, пакеты ПК и Classic проверены тестами, составом и дымовым запуском в CI).
