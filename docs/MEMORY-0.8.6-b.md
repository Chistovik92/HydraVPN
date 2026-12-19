# Память 0.8.6-b — состояние на 18.12.2026

Ветка `claude/0-8-6`, worktree `E:\Git\HydraVPN\.claude\worktrees\0-8-6`. Последний коммит до этой записи — `24ecf25` (панель WDTT); всё, что ниже, — после него.

## Цель

Бета 0.8.6-b должна содержать весь план `docs/versions/0.8.6.md`. Дальше — 0.8.6-b2 / rc1 / rc2 / rc3 по необходимости и финальный 0.8.6. Вопросы решать самостоятельно, релиз проводить самому, коммиты и push — без подтверждения. Проверять на виртуалках (WSL), а не только юнит-тестами.

## Сделано

- **Профиль домена** (Android, ПК, iOS): свойство сервера — как выдаётся его домен, а не маршрут трафика. Параметр `dp=` в ссылке, маркер Hiddify `| CDN |` убирается при импорте, выбор сохраняется при обновлении подписки. Диалоги на всех платформах, строки в 5 языках, тест `DomainProfileTest.linkCarriesTheChosenProfile`.
- **blockcheck2** (исполнитель): уровни скана `quick` / `standard` / `force`, проверки TLS 1.2 и 1.3, HTTP/3, подстановка IP. Общая часть и Android собираются, тесты зелёные. ПК-тесты дописаны, но ещё не прогнаны полностью (см. ниже). iOS собирается только в CI. HTTP/3 недоступен на JVM и Android, на iOS принудительный TLS идёт мимо движка — этот код не компилировался.
- **Slipstream**: туннель проверен вживую на стенде (`slipstream-server` + `microsocks` + `slipstream-client`, `curl` через него получил 200 от example.com). Код (модель, ссылка `slipstream://`, аргументы, движок ПК, тип сервера) — у исполнителя, отчёта ещё нет.
- **Живой тест установки WDTT-сервера** `WdttServerLiveTest.kt`: установка → состояние → токен админа → порты → перезапуск → удаление. Включается переменными `HYDRA_WDTT_LIVE=1`, `HYDRA_WDTT_ZIP`, `HYDRA_WSL_STAND=Ubuntu`, `HYDRA_SSH_TEST=172.29.99.246:22:root:-`. Архив собран локально: `scripts/build-wdtt-server.sh amd64` в WSL (в Git Bash нет `zip`).
- **Тест `DpiProbeIpBlockTest`**: самоподписанный сертификат для `CN=localhost` теперь лежит в `LocalhostKey.kt` (PKCS12 в base64, пароль `hydra-test`). Внутренние классы `sun.security.*` в тесте не компилировались.

## Найдено на стенде (не ловится юнит-тестами)

### Установка Hiddify-Manager из приложения не работает

Проверено на Ubuntu 26.04 ровно теми командами, что отправляет приложение: архив v14.2.0 (SHA-256 совпал), затем `bash scripts/install.sh --no-gui`. Установщик падает: `No module named hiddifypanel`, служба панели не поднимается.

1. **Установщик из архива не ставит пакет панели.** В официальной установке его ставит `scripts/common/hiddify_installer.sh` с GitHub (`uv pip install hiddifypanel`), и только потом запускается установщик архива. Исправление проверено на стенде: поставить закреплённый пакет в окружение панели перед установщиком — служба становится `active`, порты 80 и 443 слушаются.
   - Пакет: `hiddifypanel-14.2.0-py3-none-any.whl`, SHA-256 `d7a2965d10b01b089776a1b38f781ec3d197cf5ae745482741bbc2202c5eb05b`.
   - Адрес брать из `https://pypi.org/pypi/hiddifypanel/14.2.0/json` (`urls[].url`); путь `packages/source/h/...` отдаёт 404.
   - Имя файла должно быть настоящим именем wheel: `uv` отвергает файл с другим именем.
   - Команда в `/opt/hiddify-manager`: `source scripts/common/utils.sh; activate_python_venv; uv pip install <wheel>`. `uv` и окружение `.venv313` создаются этой же функцией, если их нет.
2. **`hiddify-panel-cli` — не бинарник, а функция оболочки** в `scripts/common/utils.sh`: `python3 -m hiddifypanel …` от пользователя `hiddify-panel`. Файла с таким именем нет нигде, поэтому поиск по имени в приложении всегда пуст — шаг «выключить автообновление» обвалил бы установку. Правильный вызов:
   `cd /opt/hiddify-manager && bash -c 'source scripts/common/utils.sh; hiddify-panel-cli <args>'`.
3. **Код возврата установщика не равен успеху.** На стенде первый полный прогон вернул 1 («Finished with errors in: Wireguard,Warp») при уже работающей панели. Код 12 — «Another installation is running» (установщик вешает переустановку в `cron` после перезагрузки). Успех нужно определять по службе панели.
4. **Команды панели 14.2.0:** `add-domain, admin-links, admin-path, all-configs, backup, import-config, get-setting, set-setting, issue-certificates, reset-owner-password, set-admin-secret, …`. Команд для нод нет — только местный API. `set-setting --key auto_update --val False` проверена (код 0); `get-setting` не принимает `--key`. `backup` и `import-config` вживую ещё не прогонялись.
5. `/usr/bin/hiddify` (обёртка): `install, apply, upgrade, start, stop, restart, status, uninstall, admin, reset-password`; ссылку админа даёт `hiddify admin`.

Оба исправления (пункт 1 — шаг с пакетом, пункт 2 — префикс вызова) внесены в `HiddifyPanel.kt` и проверены живым тестом (см. ниже).

### Живой тест WDTT-сервера — падает

Первый прогон: установка проходит, служба `active`, токен админа читается, но проверка портов (`WdttServerLiveTest.kt:64`) не проходит — не слушается 56000 или 56002. Причина не разобрана; тест удаляет сервер в блоке `finally`.

## Оба исправления установки Hiddify внесены и проверены вживую (18.12.2026)

`HiddifyPanel.installSteps()`: шаги `hiddify-wheel` (пакет панели с PyPI, сверка SHA-256) и `hiddify-venv` (постановка в окружение менеджера) перед `hiddify-install`; установщик больше не считается ошибкой по коду возврата — успех определяет служба панели; `hiddify-panel-cli` вызывается как функция оболочки. Живой тест `HiddifyLiveTest.kt` (`HYDRA_HIDDIFY_LIVE=1`) проходит: 12 шагов, служба `active`, автообновление выключено, удаление чистое. При удалении убирается и служебный пользователь панели. Системные пакеты, которые ставит сам установщик Hiddify (MariaDB, Redis, Tor), остаются на сервере. Живой тест WDTT тоже проходит.

## Открытое

- Отчёты исполнителей Slipstream и «ноды и копии Hiddify» получены; их код в дереве и закоммичен. Ноды Hiddify и восстановление копий вживую не проверялись.
- Нестабильный тест мастера обхода DPI (`DpiProbeIpBlockTest`): причина найдена разведкой 18.12.2026 — только в тестовых фейках (сервер теста отвечал, не прочитав запрос; при закрытии сокета Windows шлёл RST и клиент терял ответ). Исправлено в тесте; заодно исправлены две ошибки мастера: подстановка IP теперь сверяет сертификат (как curl), «режет TLS 1.3» показывается только если сайт не открылся по принудительному TLS 1.3; на iOS проверка HTTP-редиректа ходила на порт движка вместо 80.
- Не исправлено (найдено разведкой, не критично): неудачный запуск движка выглядит как «сайт закрыт» (долгий перебор до ~6 минут вместо ошибки); подмена DNS распознаётся только по «пустым» адресам; при числе запросов > 1 открытым считается большинство; адреса домена при проверке блокировки по IP проверяются по очереди (до минуты при многих адресах).
- Полный прогон: общие тесты, ПК (`compileKotlin`, `compileLiteKotlin`, `test`), Android, `swift test` для HydraKit — только в CI.
- Ноды Hiddify: родитель — стенд Ubuntu, нода — контейнер `nodeb` (`172.29.99.250`). Вживую не проверено.
- Обновить `CHANGELOG.md`, `docs/versions/0.8.6.md`, `docs/HANDOFF-0.8.6.md`, fastlane `98.txt`.
- Релиз (18.12.2026): тег `v0.8.6-b` перенесён на `357fe8c` (`scripts/release.sh --yes --no-wait --reissue-draft-tag`), 5 APK залиты в черновик `v0.8.6-b`. Прогон CI 50146869698, повтор (18.12.2026, вечер): всё зелёное, кроме `ios / app` — код мастера обхода DPI (`ios/Hydra/DpiModel.swift`) не компилировался: не подключён модуль `Security`, TLS-опции вставлялись в параметр TCP, у задачи проверки TLS не был указан тип. Исправлено в `9071694`; синтаксис проверен `swiftc -parse`, типы — только в CI (прогон `ios.yml`). Черновик `v0.8.6-b` не опубликован (5 APK, публикация ждёт зелёного `release.yml`). Тег стоит на `357fe8c`, без исправления iOS.
- Для повторного выпуска: перенести тег на последний коммит через `scripts/release.sh --yes --no-wait --reissue-draft-tag`.

## Релиз 0.8.6-b опубликован (18.12.2026, 22:32 МСК)

- Живая установка WDTT-сервера из опубликованного ассета `Hydra-wdtt-server-0.8.6-b-amd64.zip` (SHA-256 `ac44af6b…e03`) на стенде WSL пройдена 19.12.2026: `WdttServerLiveTest`, tests=1, failures=0.
- Тег `v0.8.6-b` → `121796b` (последний коммит перед публикацией), APK пересобраны с него. Прогон `release.yml` [50358584903](https://github.com/Chistovik92/HydraVPN/actions/runs/50358584903): первая попытка — `desktop / macos-arm64` отменён (runner не выдан), вторая — отменены `verify-payloads (macos-arm64)` и `verify-payloads (ios)` по той же причине, третья (`gh run rerun --failed`) — всё зелёное, `publish` выполнен. 33 ассета, черновик не удалялся.
- В бету вошли замечания владельца, заданные для 0.8.6-b2 (коммит `42aacbd`), и полосы прокрутки во всех списках ПК (`121796b`) — владелец решил выпустить 0.8.6-b сразу. В `CHANGELOG` они перенесены из `[0.8.6-b2]` в `[0.8.6-b]`.
- Полосы прокрутки: `ScrollBox` / `ScrollableColumn` / `ScrollLazyColumn` (`desktop/.../ui/ScrollBox.kt`); видимость читается при отрисовке (`graphicsLayer { alpha }`), потому что состояние, записанное во время layout, не доходило до composition. Проверено только рендерами без окна (`ScreenshotsTest`), в настоящем окне — нет.
- Не проверено вживую по-прежнему: удаление и анимация на реальной установке, `pkexec`, полосы в настоящем окне, Slipstream и Hiddify из приложения, мастер DPI на реальном провайдере.

## 0.8.6-b2: переделка zapret (19.12.2026)

- Замечание владельца: «логику zapret 1 и zapret 2 встроить как и логику ByeDPI через подменю», «все обходы DPI в одну вкладку и как варианты выпадающего списка — и сделать подбор стратегий».
- Сделано: одна подвкладка «Обход DPI» (`ui/DpiRoutesScreen.kt`, в Classic — `lite/DpiPanel.kt` + `lite/PacketPanel.kt`) со списком «Движок»: ByeDPI, SpoofDPI (профиль «Обход DPI») и пакетные zapret (`winws`, bol-van/zapret v72.13) и zapret2 (`winws2`). Отдельная вкладка «zapret2» удалена (`Zapret2Screen.kt`, `Zapret2Panel.kt` → `PacketPanel.kt`). В боковой панели 9 вкладок.
- Выбор хранится в `dpiEngine` настроек ПК; `dpiEngineChoice()` в `core/Zapret.kt`. Пресеты у zapret и zapret2 общие по имени (`Zapret2Preset`, у zapret стратегии — `Zapret1Preset`): «Стандартный», «Фейк и разрез», «Только разрез», «Своя стратегия». Настройки — `settings.zapret` и `settings.zapret2` (`Zapret2Settings`).
- Мастер подбора пакетных движков — `AppController.probePacket`: запускает движок на кандидата (`core/PacketWizard`: 8 у zapret, 6 у zapret2), проверяет сайты напрямую (`DpiProbe.DIRECT`, `measureDirect`), затем та же диагностика (`diagnoseDirect`). Один пакетный движок за раз (`startPacket`).
- Сборка: `zapret-v72.13.zip` (SHA-256 `c493e33a…e0c`), задача `downloadZapret`, в пакетах `resources/zapret/` (winws.exe, cygwin1.dll, WinDivert, `files/fake/` 32 файла, лицензии). Скрипты `mirror-deps.sh`, `package-desktop.sh`, `check-release-assets.sh`, `desktop.yml` обновлены. Архив загружен в зеркало `deps` 19.12.2026 (SHA-256 скачанного совпал).
- Стратегии zapret сверены с бинарником `winws.exe` (строковая таблица): все использованные опции (`--dpi-desync*`, `--wf-tcp=`, `--wf-udp=`, `--debug`) и значения (`fake`, `multisplit`, `multidisorder`, `split2`, `disorder2`, `md5sig`, `badseq`, `midsld`, маркер `method`) присутствуют; `method+2` — как в `config.default` апстрима.
- Проверено: `compileKotlin`, `compileLiteKotlin`, `:desktop:test` (417 тестов), `:shared:desktopTest` (111), `downloadZapret`, `classicPrepareWindowsX64`, отрисовки `build/ui-render/dpi-*.png`. Не проверено вживую: запуск `winws`/`winws2` (нужен администратор), подбор на реальном провайдере.
- 19.12.2026, поздно вечером: коммит `dff73ac` отправлен в `origin claude/0-8-6`. Живой запуск zapret от имени администратора проверен: `winws.exe` с командной строкой пресета «Стандартный», которую строит Hydra, работал 8 секунд без падения (три профиля desync, фильтр WinDivert для портов 80/443; отчёт `desktop/build/packet-args/live-zapret-DEFAULT.txt`). На этой машине UAC повышает права без запроса (`ConsentPromptBehaviorAdmin=0`), поэтому живые запуски доступны через `Start-Process -Verb RunAs`. Ещё не проверено живьём: zapret2 (`winws2.exe`), остальные пресеты обоих движков, подбор на реальном провайдере. Проверка `--dry-run` не получилась — вспомогательный скрипт с `Start-Process` падал, вывода движка нет.
- Возобновление: релиз `0.8.6-b2` ещё не запускался. Дальше по порядку: живой запуск `winws2.exe` и остальных пресетов; удалить временный незакоммиченный файл `desktop/src/test/.../PacketArgsDumpTest.kt` (он нужен для живых проверок); запустить `scripts/release.sh --yes --no-wait`, затем `ios.yml`; после публикации обновить `docs/HISTORY.md`, `docs/ROADMAP.md`, `docs/versions/README.md`, fastlane `99.txt`. Вспомогательные скрипты живых запусков — `C:\Users\Chist\AppData\Local\Temp\opencode\b2-winws-run.ps1` (работает) и `b2-winws-dry.ps1` (сломан).
- Не исправлено (взято из «Открытое»): подмена DNS распознаётся только по пустым адресам; при числе запросов > 1 открытым считается большинство; адреса при проверке блокировки по IP проверяются по очереди. Кандидаты на rc.

## Замечания владельца для 0.8.6-b2 (18.12.2026, коммит `42aacbd`)

- «Серверы» на ПК: список был `LazyColumn` без полосы прокрутки — добавлены `VerticalScrollbar` + `rememberScrollbarAdapter`. Полос в других списках ПК (подписки, настройки, маршруты, роутеры) по-прежнему нет.
- Пинг каскада / CDN: добавлен `DomainProfiles.pingNotApplicable` (`via` или профиль CDN/RELAY) — ПК (`Ping.route`, `watchServerPing`, строка сервера «не измеряется») и Android (`PingMeasurer.route`) не измеряют.
- Окно ПК: раньше 980×680, «Главная» не помещалась (замер `HomeFitTest`, снимки через `HYDRA_HOMEFIT_DIR`): нужно ~950 px по высоте. Блок «Аккаунт» перенесён в правую колонку, окно по умолчанию 1180×840 (`defaultWindowSize()`, не больше экрана). При 1180×840 всё помещается в подключённом состоянии; при появлении баннера обновления колонка снова прокручивается.
- Удаление: диалог с выбором «Удалить, сохранив данные» / «Удалить вместе с данными» (`--purge`). Данные лежат в `Platform.dataDir` (`hydra.json`: серверы, подписки, маршрутизация и обход DPI, профили, токен бота). Каталог данных стирает `sh`-скрипт, который ждёт выхода процесса. Анимация теперь идёт до отключения и подготовки удаления (они перенесены в `Dispatchers.IO`). Пакет DEB/RPM удаляется после закрытия окна (`pkexec` запускается скриптом после выхода, результат — `run/uninstall.log` в каталоге данных). Ошибка чтения реестра Windows больше не считается «портативная сборка».
- Не проверено вживую: сама анимация и удаление на реальной установке (Windows MSI/portable, Linux DEB/RPM с `pkexec`, macOS). На стенде WSL `pkexec` нет; проверена только логика скрипта ожидания. Classic (Swing) `--uninstall` по-прежнему не поддерживает.

## Стенд

- WSL `Ubuntu` 26.04, root, systemd, sshd 22, IP `172.29.99.246`. Дистрибутивы `hydra-tt-e2e` и `hydra-tt-wsl1` — служебные для TrustTunnel.
- На стенде остались: x-ui, контейнеры PasarGuard / Remnawave, установленная Hiddify-Manager (панель работает).
- Команды в WSL передавать файлом: ASCII-скрипт через `write`, затем `wsl -d Ubuntu -e bash -c "tr -d '\r' < /mnt/c/.../x.sh > /root/x.sh; bash /root/x.sh"`. IP стенда смотреть через `/usr/bin/hostname -I`.
- Вывод живых прогонов: `/root/hiddify-live.log`, `/root/hiddify-fix.log`, `/root/hiddify-probe.log`, `/root/hiddify-install*.log` в WSL; скрипты — `C:\Users\Chist\AppData\Local\Temp\opencode\hiddify-*.sh`, `wdtt-live.sh`.
