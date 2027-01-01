# Память 0.8.7 — окружение, пути и состояние (01.01.2027)

## Пути сборки и кэшей (всё внутри `E:\Git\HydraVPN\`)

| Что | Путь | Примечание |
| --- | --- | --- |
| Репозиторий (основной worktree, `master`) | `E:\Git\HydraVPN\` | основные ветки `main`/`master` остаются здесь |
| Рабочие worktrees | `E:\Git\HydraVPN\.claude\worktrees\0-8-7-b\` и др. | по ветке на подкаталог |
| Служебные файлы агента | `E:\Git\HydraVPN\.claude\tmp\` | общий для всех worktrees, `/.claude/` исключён из git |
| Диагностика/релиз 0.8.7-b | `E:\Git\HydraVPN\.claude\tmp\audit-087b\` | логи, `release-notes-087.md`, `release_run.sh`, скрипты проверок |
| Кэши (перенесены с C: 01.01.2027) | `E:\Git\HydraVPN\.claude\caches\` | `/.claude/` исключён из git |
| — `GOCACHE` | `E:\Git\HydraVPN\.claude\caches\go-build\` | 203112 файла, копия `C:\Users\Chist\AppData\Local\go-build` |
| — `GOMODCACHE` | `E:\Git\HydraVPN\.claude\caches\gomodcache\` | 347947 файлов, копия `C:\Users\Chist\go\pkg\mod` |
| — `GRADLE_USER_HOME` | `E:\Git\HydraVPN\.claude\caches\gradle\` | 136306 файлов, копия `C:\Users\Chist\.gradle`; там же `gradle.properties` с `org.gradle.java.home` и wrapper dists |
| Junction (созданы 02.01.2027) | `C:\Users\Chist\AppData\Local\go-build`, `C:\Users\Chist\go\pkg\mod`, `C:\Users\Chist\.gradle` → каталоги выше | проверено `verify-relocation.ps1`: `go env`, mod cache, `gradlew --version` работают; на C: освобождено ~81 ГБ |
| JDK 17 | `C:\Users\Chist\.jdks\jdk-17.0.20+8` | `org.gradle.java.home` в `.gradle\gradle.properties` (теперь на E:) |
| Android SDK / NDK | `C:\Users\Chist\AppData\Local\Android\Sdk` | NDK 29.0.14206865 для libbox; эмуляторы `hydra35`, `hydra35-clean` |
| Ключи подписи | `C:\Users\Chist\.android-keys\HydraVPN\Hydra.jks` (alias `Hydra`), конфиг `E:\Git\HydraVPN\keystore.properties` | пароль — из конфига |
| gh CLI / Git Bash | `C:\Program Files\GitHub CLI\gh.exe`, `C:\Program Files\Git\bin\bash.exe` | вход Chistovik92, scopes `repo`+`workflow` |
| Артефакты сборки | `E:\Git\HydraVPN\.claude\worktrees\<ветка>\build\` | AAR, APK, desktop-пакеты |

Правило: **ничего не выносить на диск C:**; `%TEMP%`, `C:\Users\Chist\AppData\Local\Temp\`, `C:\Windows\Temp` не использовать. Для Go-сборок `TMP`/`TEMP`/`TMPDIR` — внутри `.claude\tmp\`. Каталоги вне папки проекта на C: — чужие, удалять/очищать без проверки нельзя.

## Состояние релиза 0.8.7 (на момент записи)

- `v0.8.7-a` (`8f3b995`) и `v0.8.7-b` (`2cc674c`, prerelease, 54 ассета) опубликованы; стабильный `v0.8.7` ещё нет.
- Рабочая ветка `claude/0-8-7-b` в worktree `0-8-7-b`; `origin/master` = `77176fe` (Android `find_jar` Maven fallback + расширенный `ios-gobind-ptr.patch`). Локальный `master` в основном каталоге отстаёт — свести с `origin/master` перед финальной публикацией.
- Стабильный бамп `bd10c12`: `versionCode = 102`, `versionName = 0.8.7`, `MARKETING_VERSION = 0.8.7`, `CURRENT_PROJECT_VERSION = 102`, fastlane `102.txt`, `winPkgVersion = 0.8.799`.
- План: `54 + 2 IPA = 56` ассетов, `draft: false`, `prerelease: false`, заметки `release-notes-087.md` (9313 символов, 11027 байт, 1583 кириллических лидирующих байта, `? = 0`).
- iOS в релизный конвейер не включён (решение владельца для каждой версии): IPA собираются `.github/workflows/ios.yml` и добавляются в черновик вручную (`Hydra-ios-0.8.7-unsigned.ipa`, `HydraLite-ios-0.8.7-unsigned.ipa`).
- Генерация ObjC-заголовка (`gobind -lang=objc`, без `-prefix`): `Libbox.objc.h` одинаков (110820 байт, `D21E8C…`) для движков `b6df084` (альфа) и `9b9a3c2`. Swift писался под protocol-based API апстрима 1.14.4, поэтому после расширения патча требует правки под конкретные `@interface`-классы итераторов. GTP: `scripts/ios-gobind-ptr.patch` (939 строк) применяется строго после `scripts/ios-errno-hygiene.patch`.
- Все сообщавшиеся баги Android разобраны: «Подключается, трафик не идёт» — профиль/сервер (диагностический `Test-SB-TLS` с `sni=example.com` против REALITY-сервера), dnsproxy `SERVFAIL` — Kaspersky HTTPS inspection на хосте; регрессии приложения нет. Ядро Xray REALITY на профиле `Test-NL` работает вживую.
- Воспроизводимая сборка `scripts/build-libbox-hydra.sh` проверяется: 4 ABI собираются (`rc 0`), 449 JNI ID; найдены и правятся дефекты генерации `Libbox.kt` (пустые `class`) и полный setup патч-модуля sing-ffi.
- Сравнивать регрессии ядра/FFI следует с **`v0.8.7-a`** (на альфе всё работало), а не с `0.8.6`: коммиты `12aa1a0`, `2bfa058`, `bbf813f` и `2d32f30` между `a` и `b` меняли ядро/FFI.

## Известные CI-правки (уже в `master`)

`4131da1`, `157c498`, `a199c6b`, `94b8fdb`, `e230a70`, `2cc674c`, `6f721ba`, `d00266f` (`go-version: '1.27.x'`, cache `...-ios-v2`), `05e5485` (`LC_ALL=C sort`), `d364de1` (`Shared/TunnelLocalization.swift` в `HydraTunnel`/`HydraAWG`), `bd10c12` (стабильный бамп), `8d20ede` (AAR/локаль тестов/`CVarArg`), `944c1a0` (docs), `c01b414` (Go env в `dist["Env"]`), `5cb406a` (locale `hydra.lang`), `77176fe` (Maven fallback + указатели `Setup`/`StartOrReloadService`).

## Чистка репозитория и память

- Список удалённых/сохранённых «обрывков» и кэшей: `docs/MEMORY-0.8.7-cleanup.md`.
- Пути окружения и кэшей зафиксированы здесь и в `AGENTS.md` (раздел «Кэши сборки и временные файлы — только на диске E:»).
- Сравнивать регрессии ядра Android/FFI с **`v0.8.7-a`** (на альфе всё работало).
