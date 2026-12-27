# Hydra для компьютера (Windows · Linux · macOS)

Клиент на Compose Desktop; ядро hiddify-sing-box `8bbc71e` (и Xray-core как второе) запускается отдельным процессом. Данные,
парсеры ссылок, конфиг sing-box, клиенты бота и роутера и поиск обновлений — общий модуль [`:shared`](../shared).
Общая стратегия — [docs/MULTIPLATFORM.md](../docs/MULTIPLATFORM.md).

## Что умеет (0.8.6)

- **Подключение:** «Системный прокси» (HTTP+SOCKS5 на 127.0.0.1, без прав администратора) или **TUN** (весь
  трафик ОС; Windows — запуск от администратора, Linux — один раз pkexec, macOS — пароль при подключении).
  **Запуск от администратора** (0.7.16, Windows): «Настройки → Права администратора» и меню трея — в любом режиме, не только для TUN. Системный прокси при
  отключении, выходе и аварийном завершении (скрытый «страж» PowerShell) возвращается к прежним настройкам; прежний ручной прокси GNOME/KDE сохраняется целиком.
  Kill switch, автопереподключение, автозапуск (сразу в трей), раздача VPN в локальную сеть.
- **Протоколы (0.8.6):** VLESS (REALITY/Vision), VMess, Trojan, Shadowsocks, Hysteria2, TUIC, WireGuard и протоколы/транспорты Hiddify-Manager (AnyTLS, SSH, Snell, Mieru, Naive, ECH, WARP и др.). Движки hiddify-sing-box `8bbc71e` и Xray 26.11.9 переключаются в Настройки → Движки. AmneziaWG, SSTP, L2TP — пока только Android; **olcRTC, OpenFlux 0.17.1, WDTT, Slipstream (Linux), TrustTunnel** — клиенты-подпроцессы, sing-box работает мостом к их SOCKS5. «Мои серверы» — установка панелей (3x-ui, s-ui, x-ui, PasarGuard, Remnawave, Nexora, Hiddify-Manager, WDTT), ноды и копии баз.
- **Подписки и аккаунт:** импорт из буфера/ссылки, автообновление, **вход через бота «Радар»**
  (Настройки → «Аккаунт Hydra VPN»), срок и трафик на главной, приватный DNS для вошедших.
- **Маршруты** (вкладки «Программы · Сайты и IP · Обход DPI · Выходы · Страны и профили», выпадающие списки): по программам (процесс/путь), по сайтам и IP,
  по странам (GeoIP), правила «условие → выход» с «И»/«НЕ», группы выходов и цепочки, DNS, фрагментация TLS, MTU, IPv6, профили маршрутизации.
- **Обход DPI (0.8.6):** все движки в одном месте («Маршруты» → «Обход DPI»): ByeDPI, SpoofDPI, пакетные zapret и zapret2 (Windows 10+); мастер подбора по правилам blockcheck (все проверки, диагноз подмены DNS), 60 стратегий или свой список; **Telegram по WebSocket** (0.7.14) и кнопка «Подключить Telegram к прокси», geo-базы с автообновлением.
  Подробно — [docs/ROUTING.md](../docs/ROUTING.md).
- **Значок** (Настройки → Оформление, 0.7.14): 4 варианта; окно, панель задач и трей меняются сразу, ярлыки «Пуска»/рабочего стола (Windows) и `.desktop` (Linux) — сами.
- **Роутеры:** вкладка «Роутеры» — сопряжение (`hydravpn-router://…`), статус, узлы, **разделы**
  (включить/выключить, править, добавить, удалить), подписки («отправить на роутер»), **подключение роутера к боту**,
  диагностика, журнал, перезапуск. Раздел с личными ссылками роутер отдаёт замаскированными — такой раздел из
  приложения править нельзя (запись стёрла бы ключи), его правят в веб-интерфейсе роутера.
- **Обновления:** «Обновить» скачивает файл для вашей ОС и архитектуры (MSI/EXE или ZIP, DEB/RPM/AppImage/tar.gz,
  DMG), сверяет SHA-256 из релиза и запускает установщик. AppImage заменяет сам себя; **portable-ZIP (Windows), tar.gz (Linux) и .app (macOS) подменяют свою папку сами** и перезапускаются (старая версия остаётся как `.old`, пока новая не запустится).

## Где лежат данные

`hydra.json` (серверы, подписки, настройки, токен бота — файл с правами только для владельца) в:
Windows `%APPDATA%\Hydra`, macOS `~/Library/Application Support/Hydra`, Linux `$XDG_CONFIG_HOME/hydra`.
В резервную копию токен бота не попадает.

## Сборка и запуск

```bash
./gradlew :desktop:run                 # запуск (ядро скачивается и проверяется по SHA-256)
./gradlew :desktop:test                # тесты: конфиги, маршрутизация, хранилище, бот, роутер, обновления, рендер экранов
./gradlew :desktop:packageDistributionForCurrentOS   # пакет для своей ОС
```

Приватный DNS Hydra VPN — секрет сборки: `-PhydraPrivateDns=https://…` или переменная `HYDRA_PRIVATE_DNS`.
Домен CfProxy для «Telegram через WebSocket» — также из сборки: `-PhydraTgWsCfDomain=…` или `HYDRA_TGWS_CF_DOMAIN`.

### Проверки на живых серверах (по желанию)

- **Роутер:** запустите `hydravpn-router start -c config.yaml` (с `settings.api_listen` и `api_token`), затем
  `HYDRA_ROUTER_URL=http://127.0.0.1:18088 HYDRA_ROUTER_TOKEN=… ./gradlew :desktop:test --tests '*RouterLiveTest*'`.
  Без переменных эти тесты пропускаются.
- **Бот:** `BotLiveTest` поднимает локальную заглушку бота по контракту `docs/API_APPS.md` и проходит весь путь:
  вход по коду, подписки, смена ссылки, выключение, отзыв токена.
- **Скриншоты для README:** `HYDRA_SCREENSHOTS_DIR=docs/screenshots ./gradlew :desktop:test --tests '*ScreenshotsTest*'`.

Релиз всех платформ одним конвейером — [`scripts/release.sh`](../scripts/release.sh) и
[`.github/workflows/release.yml`](../.github/workflows/release.yml).
