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
- Релиз (18.12.2026): тег `v0.8.6-b` перенесён на `357fe8c` (`scripts/release.sh --yes --no-wait --reissue-draft-tag`), 5 APK залиты в черновик `v0.8.6-b`. Прогон CI 50146869698: Linux (x64/arm64), macOS x64, Windows x64, Classic, `wdtt-server`, `awg-server` — успех; `desktop / macos-arm64` и `ios / hydrakit` отменены, не начавшись (журналов нет). Запущен повтор `gh run rerun 50146869698 --failed`. Итог повтора не зафиксирован (компьютер выключен). Проверить: `gh run view 50146869698`, затем `gh release view v0.8.6-b`; если задачи снова отменены — повторить rerun, если упали — читать журнал задачи. Черновик релиза `v0.8.6-b` не удалять.

## Стенд

- WSL `Ubuntu` 26.04, root, systemd, sshd 22, IP `172.29.99.246`. Дистрибутивы `hydra-tt-e2e` и `hydra-tt-wsl1` — служебные для TrustTunnel.
- На стенде остались: x-ui, контейнеры PasarGuard / Remnawave, установленная Hiddify-Manager (панель работает).
- Команды в WSL передавать файлом: ASCII-скрипт через `write`, затем `wsl -d Ubuntu -e bash -c "tr -d '\r' < /mnt/c/.../x.sh > /root/x.sh; bash /root/x.sh"`. IP стенда смотреть через `/usr/bin/hostname -I`.
- Вывод живых прогонов: `/root/hiddify-live.log`, `/root/hiddify-fix.log`, `/root/hiddify-probe.log`, `/root/hiddify-install*.log` в WSL; скрипты — `C:\Users\Chist\AppData\Local\Temp\opencode\hiddify-*.sh`, `wdtt-live.sh`.
