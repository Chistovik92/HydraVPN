# HydraVPN

## Локальное окружение сборки/релиза (машина владельца, Windows)

Ключи подписи и инструменты для сборки и выпуска релиза лежат на этой машине. Пути:

**Ключи подписи Android**
- Keystore: `C:\Users\Chist\.android-keys\HydraVPN\Hydra.jks` (alias `Hydra`)
- Конфиг подписи: `E:\Git\HydraVPN\keystore.properties` (в `.gitignore`; внутри `storeFile`/`storePassword`/`keyAlias`/`keyPassword` — пароль брать оттуда)
- Бэкап пароля: `C:\Users\Chist\.android-keys\HydraVPN\Hydra.jks.password.txt`

**Инструменты**
- JDK 17 (для сборки Android): `C:\Users\Chist\.jdks\jdk-17.0.20+8` — подключён через `org.gradle.java.home` в `C:\Users\Chist\.gradle\gradle.properties`. Есть и JDK 21: `C:\Users\Chist\.jdks\jdk-21.0.12.1+1`. Дефолтный `java` в PATH — Oracle JDK 26, для сборки НЕ годится.
- Android SDK: `C:\Users\Chist\AppData\Local\Android\Sdk` (переменная `ANDROID_HOME`)
- gh CLI: `C:\Program Files\GitHub CLI\gh.exe` (вход: Chistovik92, scopes `repo`+`workflow`)
- Git Bash: `C:\Program Files\Git\bin\bash.exe` (запуск bash-скриптов на Windows)
- Gradle: обёртка `./gradlew` (Gradle 8.9), сборщик определяет `scripts/release.sh` сам.

**Запуск релиза** (пример 0.8.3-rc1, 12.11.2026): через Git Bash
`export JAVA_HOME='C:/Users/Chist/.jdks/jdk-17.0.20+8' && ./scripts/release.sh --yes --no-wait`
(`--yes` пропускает интерактивный вопрос; `--no-wait` не ждёт CI — desktop/iOS достраивает `release.yml` и сам публикует черновик). Без `JAVA_HOME` обёртка берёт Oracle JDK 26 и падает.

## Рабочие ветки, worktrees и сохранение прогресса

- Основные ветки `main`/`master` остаются в основном каталоге проекта: `E:\Git\HydraVPN\`.
- Все остальные рабочие ветки, включая текущие feature/alpha/beta/fix-ветки, хранить как Git worktrees в `E:\Git\HydraVPN\.claude\worktrees\` (отдельный подкаталог на ветку). Не оставлять их во временных worktrees OpenCode/Claude под профилем пользователя.
- Прогресс периодически сохранять коммитами и push в соответствующую ветку на GitHub. **Коммит и push — напрямую, без запроса подтверждения** (указание владельца 12.12.2026: «все пуши без запроса — делай напрямую»; заменяет прежнее правило запрашивать подтверждение перед каждым коммитом/push).

## Кириллица и кодировка (ВАЖНО, Windows/PowerShell)

Рецепт от 30.11.2026, после порчи текстов релиза v0.8.5-b (тело релиза, заголовок и тело issue #58, файл истории — все получили literal `?` вместо кириллицы):

- **Пайп `@'...'@ | python -` ЛОМАЕТ кириллицу**: stdin в PowerShell кодируется `$OutputEncoding` (ASCII), каждый не-ASCII символ становится literal `?`. Погибает тихо — синтаксис валиден, текст бит. НЕ передавать кириллицу через пайпы в python.
- **Кириллица в аргументах командной строки gh тоже не выживает** (заголовок issue пришёл с `?`). Аргументы gh — только ASCII.
- **Правило 1 — писать кириллицу в файлы ТОЛЬКО нативным инструментом `write`** (проверен побайтово: чистый UTF-8 без BOM). `edit` — тот же механизм, тоже допустим.
- **Правило 2 — на GitHub контент отправлять файлами, не аргументами**: тело релиза `gh release edit --notes-file <файл>`; правки issue/полей — `gh api -X PATCH ... --input payload.json`, где JSON собирает ASCII-python-скрипт из UTF-8-файлов (`json.dumps(..., ensure_ascii=False)`).
- **Правило 3 — верифицировать не «remote == local», а сами байты**: у удалённого текста должны присутствовать кириллические байты (`\xd0`/`\xd1`) и счётчик `?` — ноль (кроме легитимных вопросительных знаков). Сравнение с локальным файлом ловит только рассинхрон, но не общую порчу — битый локальный файл == битый удалённый.
- PowerShell `>` пишет UTF-16 (декодировать `raw.decode("utf-16")`). bash-скрипты — ASCII-содержимое, писать в temp-файл и запускать файлом. Длинные commit-сообщения — `git commit -F <файл>` (файл — через `write`). jq/`--jq`-фильтры с пробелами в PowerShell рвутся на аргументы — упрощать фильтр.

## Claude Code History

Полная история диалогов с Claude Code по этому проекту: `claude-history/_INDEX.md` (индекс) и `claude-history/*.md` (полные диалоги user/assistant с таймстампами и упоминаниями инструментов). Используй для контекста при дальнейшей разработке: — roadmap, принятые решения, известные баги и их фиксы.
