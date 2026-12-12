# 0.8.6-a — передача контекста (продолжить в другом чате)

Дата: 07.12.2026 (ночь). Ветка `claude/0-8-6`, worktree `E:\Git\HydraVPN\.claude\worktrees\0-8-6`.
План выпуска и список «не реализовано»: `docs/versions/0.8.6.md` (раздел «Не реализовано на 12.12.2026 (делится между альфами)»).

## Где мы

- HEAD = `origin/claude/0-8-6`. Последние коммиты: `482e03a` (ядро), `ff0e6cb`/`573586c` (протоколы форка, Kotlin + Swift),
  `086d6fb`/`048c3f0` (DPI: SpoofDPI), `5671f9c` (zapret2), `547d02a` (клиент WDTT), `d13ac7b` (WDTT как библиотека + мост iOS),
  `4a82a88` (вкладка WDTT на всех платформах, порт WDTT на iOS).
- Версии уже выставлены: Android `versionCode 96`, `versionName 0.8.6-a`; iOS `0.8.6-a` / `96`.
- Права владельца: полные, коммит и push после каждого блока без отдельного подтверждения; релиз 0.8.6-a — когда код готов.
- Постоянное указание: «продолжай по плану и при нахождении ошибок — правь их». Свои ошибки записывать в Git (это указание).

## Сделано в 0.8.6

1. Ядро — форк hiddify/hiddify-sing-box `8bbc71e` (ветка v5) на всех платформах; Windows 7 Classic — стоковый sing-box 1.14.7.
2. Протоколы форка в ссылках/конфигах: Kotlin (`HiddifyLinks.kt`) и Swift (`HiddifyLinks.swift`, пакет `ios/Packages/HydraKit`).
3. Мастер обхода DPI — логика blockcheck2 (редирект, подмена DNS, блокировка по IP, скан TTL).
4. Движки DPI: ByeDPI (был), SpoofDPI 1.7.0 (второй, все платформы, на iOS в процессе расширения), zapret2/winws2 (отдельная вкладка, Windows 10+).
5. WDTT/qWDTT: клиент SpaceNeuroX v1.5.0 + `scripts/wdtt-hydra.patch`, только VK Teams без капчи; Android/ПК — подпроцесс SOCKS5 → sing-box; iOS — мост `hydrawdtt` в Libbox.xcframework (порт 10812).
6. Вкладка «WDTT» на Android (6-я в навигации), ПК (Compose + Classic) и iOS.

## Что осталось до 0.8.6-a (коротко; подробно — в плане)

1. Панель WDTT (`ServerKind.WDTT` в «Мои серверы») + CI-сборка `wdtt-server` linux amd64/arm64 из форка `Chistovik92/proxy-turn-vk-android`.
2. Панель Hiddify-Manager: установка и ноды — кода нет.
3. Лицензии в пакеты: LGPL (WinDivert, Cygwin) с предложением исходников, GPL-3.0 (клиент WDTT).
4. Опубликовать архив zapret2 в зеркале `deps`.
5. Переводы: uk — 34 русские строки; zh-rCN — 91, fa — 89 совпадают с английским (`dpi_ps_*`, `rh_*`, `tgp_*`, `tgws_*`).
6. CHANGELOG (записи 0.8.6-a нет), `docs/ECOSYSTEM.md`, заметки о проверках, `hydra_086_precommit_check.py` перед коммитом.
7. Локальные сборки и CI ни разу не запускались для 0.8.6 (APK с `libspoofdpi.so`/`libwdtt.so`, пакеты ПК/Classic, `ios.yml`, `release-guard.yml`).
8. Живые проверки за владельцем: туннель на устройстве, WDTT до настоящего сервера, zapret2 (нужен администратор), SpoofDPI против провайдера, панели на VPS.
9. Открытый вопрос: профили доменов (CDN/Relay) в маршрутизации.

Порядок: 1 → 2 → 3 → 4 → 5 → 6 → локальные сборки → CI → `./scripts/release.sh`.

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

## Непроверенное (не выдавать за проверенное)

Живой туннель WDTT, сборка приложения iOS, память iOS при многих потоках, экраны вкладки WDTT глазами, `winws2` вживую, обход DPI реального провайдера, панели на VPS, все артефакты 0.8.6 (APK, пакеты ПК/Classic, xcframework) и CI.
