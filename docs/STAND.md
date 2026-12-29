# Локальный стенд для проверок (машина владельца, Windows)

Записано 26.12.2026. Здесь собрано то, что установлено на этой машине для живых проверок (не только unit-тестов).
VirtualBox и Hyper-V нет.

## Что есть

| Стенд | Что это | Для чего |
|---|---|---|
| WSL2 `Ubuntu` | дистро WSL2, основной стенд: SSH без пароля от root | панели, «Мои серверы», копии баз, серверы в контейнерах |
| WSL2 `hydra-tt-e2e` | дистро WSL2 | TrustTunnel, сквозные проверки |
| WSL2 `hydra-tt-wsl1` | дистро WSL2 | TrustTunnel |
| AVD `hydra35` | эмулятор Android SDK (Android 15) | приложение вживую, скриншоты для README |
| AVD `hydra35-clean` | эмулятор SDK без установленного приложения | чистая установка и обновление |
| AVD `hydra35-dnsprox2` | рабочая копия `hydra35` (черновые проверки, 3,9 ГБ) | запасная; данные лежат в проекте: `E:\Git\HydraVPN\.claude\tmp\avd\hydra35-dnsprox2.avd` (перенесён с `C:\` 30.12.2026, регистрация — `hydra35-dnsprox2.ini` в каталоге AVD SDK). Не нужна — удалить папку `avd` в `.claude\tmp` и `.ini` |

Список дистро: `wsl -l -v`. Список эмуляторов: `%LOCALAPPDATA%\Android\Sdk\emulator\emulator.exe -list-avds`.

## Как запускать

- **Живые тесты ПК на стенде WSL.** Переменная `HYDRA_WSL_STAND=<дистро>` подменяет SSH-сеансы на `wsl.exe` для адресов стенда
  (`172.29.99.246` — сам WSL, `172.29.99.250` — контейнер `nodeb`). Отдельным тестам нужны свои переменные — они перечислены
  в комментарии перед классом (`HYDRA_XUIA_LIVE`, `HYDRA_XRAY`, `HYDRA_WDTT_LIVE`, `HYDRA_HIDDIFY_LIVE`).

  ```powershell
  $env:JAVA_HOME = 'C:\Users\Chist\.jdks\jdk-17.0.20+8'; $env:HYDRA_WSL_STAND = 'Ubuntu'
  .\gradlew.bat :desktop:test --offline --tests "*WdttServerLiveTest" -i
  ```

  Тест без нужных переменных не падает, а пропускается — смотрите в выводе `SKIPPED`, а не только код выхода.
- **Пакетные движки (zapret, zapret2)** требуют прав администратора; оболочка сборки их не имеет. Запускать с повышением
  отдельным скриптом (`Start-Process powershell -Verb RunAs`), передавая готовые аргументы из `desktop/build/packet-args/`.
- **Эмулятор:** запустить AVD `hydra35`, поставить APK через `adb install -r`. Debug-сборка имеет другой идентификатор
  (`ru.gidravpn.hydra.debug`) — не перепутать с release `ru.gidravpn.hydra`.

## Что проверялось на стенде

- 26.12.2026 (0.8.6): копия базы `x-ui` с журналом WAL — `ServerOps.backupPanelsStep()` на `Ubuntu`, целостность `ok`.
