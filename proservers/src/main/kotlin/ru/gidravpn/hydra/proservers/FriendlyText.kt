package ru.gidravpn.hydra.proservers

/** Понятное объяснение: что случилось ([title]) и что делать ([advice]); [raw] — исходный технический текст (под спойлером и для обращения в поддержку). */
data class Friendly(val title: String, val advice: String, val raw: String)

/** Строка проверки сервера для человека: зелёная галочка или красный крест с подсказкой. */
data class CheckItem(val ok: Boolean, val title: String, val help: String)

/**
 * Простые тексты для экранов «Мои серверы» (0.8.1-a): без жаргона — ни «SSH», ни «systemd», ни «NAT» в первой строке.
 * Технические подробности остаются в журнале и под кнопкой «Подробности». Язык ([UiLang]): русский по умолчанию, английский,
 * с 0.8.1-rc2 — украинский, персидский и китайский ([FriendlyI18n]; Android выбирает по языку приложения).
 */
object FriendlyText {

    private fun t(l: UiLang, ru: String, enText: String) = when (l) {
        UiLang.RU -> ru
        UiLang.EN -> enText
        else -> FriendlyI18n.tr(l, enText) ?: enText
    }

    /** `%s` по порядку (без `String.format`: у персидской локали он меняет цифры). */
    private fun fmt(s: String, vararg a: String): String { var r = s; a.forEach { r = r.replaceFirst("%s", it) }; return r }

    private fun lang(en: Boolean) = if (en) UiLang.EN else UiLang.RU

    /** Превращает ошибку подключения/установки в объяснение и совет. */
    fun explain(raw: String, en: Boolean = false): Friendly = explain(raw, lang(en))

    fun explain(raw: String, en: UiLang): Friendly {
        val r = raw.lowercase()
        fun f(ru: String, ruAdvice: String, enTitle: String, enAdvice: String) = Friendly(t(en, ru, enTitle), t(en, ruAdvice, enAdvice), raw)
        return when {
            "отпечаток сервера изменился" in r || "hostkeymismatch" in r || "host key" in r && "chang" in r ->
                f("Сервер выглядит иначе, чем в прошлый раз",
                    "Так бывает, если сервер переустановили. Если вы его не переустанавливали — не продолжайте: возможно, подключение перехватывают. Если переустанавливали — удалите запись о сервере из списка и добавьте его заново.",
                    "The server looks different from last time",
                    "This happens when a server is reinstalled. If you did not reinstall it, stop: the connection may be intercepted. If you did, remove the server from the list and add it again.")
            "auth fail" in r || "auth cancel" in r || "authentication" in r || "permission denied" in r || "userauth" in r ->
                f("Сервер не принял логин или пароль",
                    "Проверьте пароль из письма хостинга: лучше не вводить его вручную, а скопировать. Имя пользователя обычно root. Если пароль меняли в панели хостинга — введите новый.",
                    "The server did not accept the login or password",
                    "Check the password from the hosting email: better to copy it than to type it. The user is usually root. If you changed the password in the hosting panel, enter the new one.")
            "timed out" in r || "timeout" in r || "не ответил за" in r ->
                f("Сервер не ответил вовремя",
                    "Проверьте, что сервер включён и адрес введён верно. Иногда доступ закрывает файрвол хостинга — откройте в панели хостинга порт 22 (SSH) или обратитесь в поддержку.",
                    "The server did not answer in time",
                    "Check that the server is on and the address is correct. Sometimes the hosting firewall blocks access: open port 22 (SSH) in the hosting panel or contact their support.")
            "connection refused" in r || "econnrefused" in r ->
                f("Сервер отказал в подключении",
                    "На сервере не включён удалённый вход или указан неверный порт. Обычно это порт 22. Проверьте адрес и порт в письме хостинга.",
                    "The server refused the connection",
                    "Remote login is off on the server or the port is wrong. It is usually port 22. Check the address and port in the hosting email.")
            "unknownhost" in r || "unknown host" in r || "nodename nor servname" in r || "unable to resolve" in r ->
                f("Не удалось найти такой адрес",
                    "Проверьте, что адрес введён без опечаток и пробелов. Он выглядит как четыре числа через точки, например 203.0.113.5.",
                    "Could not find this address",
                    "Check the address for typos and spaces. It looks like four numbers separated by dots, for example 203.0.113.5.")
            "enetunreach" in r || "network is unreachable" in r || "no route to host" in r || "нет доступа в интернет" in r ->
                f("Нет подключения к интернету",
                    "Проверьте интернет на этом устройстве. Если включён другой VPN или прокси — отключите его и повторите.",
                    "No internet connection",
                    "Check the internet on this device. If another VPN or proxy is on, turn it off and try again.")
            "algorithm negotiation" in r || "kex" in r && "fail" in r ->
                f("Не получилось договориться о шифровании",
                    "Сервер слишком старый или настроен очень строго. Нажмите «Скопировать подробности» и отправьте нам — подскажем, что сделать.",
                    "Could not agree on encryption",
                    "The server is too old or very strict. Tap “Copy details” and send it to us — we will tell you what to do.")
            "контрольная сумма" in r || "checksum" in r ->
                f("Загруженный файл оказался повреждён",
                    "Для вашей безопасности установка остановлена. Повторите попытку; если ошибка повторяется — проблема в сети или у хостинга.",
                    "The downloaded file is damaged",
                    "For your safety the installation was stopped. Try again; if it repeats, the problem is the network or the hosting.")
            "не удалось скачать" in r || "curl" in r && "fail" in r || "could not resolve host" in r ->
                f("Сервер не смог скачать нужные файлы",
                    "Сервер не выходит в интернет или GitHub для него недоступен. Проверьте это в панели хостинга или напишите в их поддержку.",
                    "The server could not download the files",
                    "The server has no internet or cannot reach GitHub. Check it in the hosting panel or ask their support.")
            "let's encrypt" in r || "порт 80" in r || "сертификат" in r && ("получить" in r || "не появились" in r || "не запустилась" in r) ->
                f("Не удалось получить сертификат для панели",
                    "Для сертификата нужен открытый снаружи порт 80. Откройте его в панели хостинга (или выключите там файрвол) и нажмите «Включить HTTPS» ещё раз. Пока панель работает без шифрования.",
                    "Could not get a certificate for the panel",
                    "The certificate needs port 80 open from outside. Open it in the hosting panel (or turn off its firewall) and tap “Enable HTTPS” again. The panel keeps working without encryption for now.")
            "туннель к панели" in r ->
                f("Не получилось открыть защищённый туннель к панели",
                    "Панель закрыта извне, поэтому Hydra открывает её через сервер. Проверьте, что сервер включён и данные входа верны, и повторите.",
                    "Could not open the secure tunnel to the panel",
                    "The panel is closed from outside, so Hydra opens it through the server. Check that the server is on and the sign-in data is correct, then try again.")
            "порт" in r && ("занят" in r || "busy" in r) ->
                f("Этот порт уже занят",
                    "Откройте «Дополнительно» и выберите другой порт, например 443 или любой от 20000 до 60000.",
                    "This port is already in use",
                    "Open “Advanced” and choose another port, for example 443 or any from 20000 to 60000.")
            "панель недоступна по сети" in r ->
                f("Не получилось связаться с панелью",
                    "Скорее всего, порт панели закрыт файрволом хостинга. Откройте этот порт в панели хостинга или управляйте панелью через её сайт.",
                    "Could not reach the panel",
                    "The panel port is probably closed by the hosting firewall. Open it in the hosting panel or manage the panel through its website.")
            "уже стоит 3x-ui" in r ->
                f("На сервере уже есть 3x-ui",
                    "Повторно ставить её не нужно. Откройте её сайт и создайте пользователя там, либо подключите уже установленную панель.",
                    "3x-ui is already on this server",
                    "No need to install it again. Open its website and create a user there.")
            else -> f("Что-то пошло не так",
                "Нажмите «Скопировать подробности» и отправьте нам — разберёмся. Установка остановлена, ничего лишнего на сервере не осталось.",
                "Something went wrong",
                "Tap “Copy details” and send it to us. The installation was stopped, nothing extra is left on the server.")
        }
    }

    /** Результат проверки сервера — списком «зелёных галочек» с понятными подсказками. */
    fun checklist(pre: Preflight, en: Boolean = false): List<CheckItem> = checklist(pre, lang(en))

    fun checklist(pre: Preflight, en: UiLang): List<CheckItem> = listOf(
        CheckItem(pre.arch in setOf("amd64", "arm64", "armv7"),
            fmt(t(en, "Подходящая система: %s (%s)", "Suitable system: %s (%s)"), pre.osName.ifBlank { "Linux" }, pre.arch),
            t(en, "Нужен Linux на обычном процессоре. Лучше всего подходят Debian и Ubuntu.", "Linux on a regular processor is needed. Debian and Ubuntu work best.")),
        CheckItem(pre.root, t(en, "Есть права администратора", "Administrator rights are available"),
            t(en, "Войдите под пользователем root — его пароль указан в письме хостинга.", "Sign in as user root — its password is in the hosting email.")),
        CheckItem(pre.systemd, t(en, "Система современная (поддерживает фоновые службы)", "The system is modern (supports background services)"),
            t(en, "Выберите при аренде более новую систему: Debian 10+ или Ubuntu 20.04+.", "When renting, choose a newer system: Debian 10+ or Ubuntu 20.04+.")),
        CheckItem(pre.portFree, t(en, "Нужный порт свободен", "The needed port is free"),
            t(en, "Порт уже занят другой программой. Откройте «Дополнительно» и выберите другой.", "The port is used by another program. Open “Advanced” and pick another.")),
        CheckItem(pre.internet, t(en, "Сервер выходит в интернет", "The server can reach the internet"),
            t(en, "Сервер не может скачать файлы. Обратитесь в поддержку хостинга.", "The server cannot download files. Contact your hosting support.")),
    )

    /** Что реально произойдёт на сервере — по одной простой фразе на шаг (команды видны под спойлером «Подробности»). */
    fun planSentences(kind: ServerKind, openFirewall: Boolean, en: Boolean = false): List<String> = planSentences(kind, openFirewall, lang(en))

    /** [https] — у панелей s-ui / x-ui сразу получить сертификат (0.8.1-rc2). [fqdn] (0.8.7) — домен из анкеты: фраза о сертификате на него (WDTT — без домена, как раньше). */
    fun planSentences(kind: ServerKind, openFirewall: Boolean, en: UiLang, https: Boolean = false, fqdn: String = ""): List<String> {
        val base = planSentencesBase(kind, openFirewall, en, https)
        val d = PanelCert.domain(fqdn) ?: return base
        if (!PanelCert.supports(kind.panel ?: return base)) return base
        val cert = when (kind) {
            ServerKind.PANEL_PASARGUARD -> fmt(t(en, "Установщик выпустит бесплатный сертификат Let's Encrypt на домен %s и будет продлевать его сам", "The installer issues a free Let's Encrypt certificate for %s and renews it by itself"), d)
            ServerKind.PANEL_REMNAWAVE -> fmt(t(en, "Домен %s уйдёт в настройки панели; если сайт открывается из интернета — сертификат на него выпускает и продлевает прокси Caddy", "The domain %s goes into the panel settings; if the website is opened from the internet, the Caddy proxy issues and renews its certificate"), d)
            ServerKind.PANEL_HIDDIFY -> fmt(t(en, "Добавим домен %s в панель и получим на него бесплатный сертификат Let's Encrypt — панель продлевает его сама", "Add the domain %s to the panel and get a free Let's Encrypt certificate for it — the panel renews it by itself"), d)
            ServerKind.PANEL_ADGUARD -> fmt(t(en, "Выпустим бесплатный сертификат Let's Encrypt на домен %s и включим шифрованный DNS (DoH и DoT); сертификат продлевается сам", "Issue a free Let's Encrypt certificate for %s and turn on encrypted DNS (DoH and DoT); the certificate renews by itself"), d)
            else -> fmt(t(en, "Получим бесплатный сертификат Let's Encrypt на домен %s — панель будет отвечать по HTTPS; сертификат продлевается сам, панель перезапускается после продления", "Get a free Let's Encrypt certificate for %s — the panel answers over HTTPS; the certificate renews by itself and the panel restarts after each renewal"), d)
        }
        return base + cert
    }

    private fun planSentencesBase(kind: ServerKind, openFirewall: Boolean, en: UiLang, https: Boolean): List<String> = when (kind) {
        ServerKind.AMNEZIAWG -> buildList {
            add(t(en, "Загрузим на сервер программу VPN (проверим, что файлы не повреждены)", "Download the VPN program to the server (we verify the files are intact)"))
            add(t(en, "Создадим ключи и настройки — они хранятся у вас на устройстве и копией на самом сервере (только для администратора)", "Create keys and settings — they are kept on your device and as a copy on the server itself (admin only)"))
            add(t(en, "Включим пересылку трафика, чтобы сервер мог выпускать устройства в интернет", "Turn on traffic forwarding so the server can let devices out to the internet"))
            add(t(en, "Настроим автозапуск: VPN будет работать после перезагрузки сервера", "Set up autostart: the VPN keeps working after a server reboot"))
            if (openFirewall) add(t(en, "Откроем нужный порт в защите сервера", "Open the needed port in the server firewall"))
            add(t(en, "Проверим, что VPN запустился, и добавим готовое подключение в «Серверы»", "Check that the VPN started and add the ready connection to “Servers”"))
        }
        ServerKind.OPENFLUX -> listOf(
            t(en, "Скачаем официальный установщик узла OpenFlux и проверим его подлинность", "Download the official OpenFlux node installer and verify it"),
            t(en, "Установим узел и настроим автозапуск", "Install the node and set up autostart"),
            t(en, "Выберем свободный порт", "Pick a free port"),
            t(en, "Проверим, что узел запустился, и покажем готовую ссылку для подключения", "Check the node started and show the ready connection link"),
        )
        ServerKind.PANEL_3XUI -> listOf(
            t(en, "Скачаем официальную панель 3x-ui указанной версии", "Download the official 3x-ui panel of the stated version"),
            t(en, "Установим её и придумаем надёжный логин и пароль", "Install it and generate a strong login and password"),
            t(en, "Создадим первого пользователя и готовое подключение (VLESS + Reality)", "Create the first user and a ready connection (VLESS + Reality)"),
            t(en, "Добавим это подключение в «Серверы» — останется нажать «Подключить»", "Add this connection to “Servers” — you only need to tap “Connect”"),
        )
        ServerKind.PANEL_SUI, ServerKind.PANEL_XUI -> listOfNotNull(
            fmt(t(en, "Скачаем официальную панель %s указанной версии", "Download the official %s panel of the stated version"), kind.panel!!.title),
            t(en, "Установим её и зададим надёжный логин, пароль и случайный адрес панели", "Install it and set a strong login, password and a random panel address"),
            if (https) t(en, "Получим бесплатный сертификат, чтобы панель открывалась по HTTPS", "Get a free certificate so the panel opens over HTTPS") else null,
            t(en, "Проверим, что панель открывается", "Check that the panel opens"),
            t(en, "Пользователей и подключения вы заведёте на сайте панели — кнопка «Открыть панель»", "You create users and connections on the panel website — the “Open panel” button"),
        )
        ServerKind.PANEL_REMNAWAVE -> listOf(
            fmt(t(en, "Поставим Docker, если его нет, и панель %s закреплённой версии (база и кэш — в контейнерах)", "Install Docker if missing and the %s panel of a pinned version (database and cache in containers)"), kind.panel!!.title),
            t(en, "Добавим небольшой прокси, чтобы сайт панели открывался через защищённый туннель Hydra — снаружи её не найти", "Add a small proxy so the panel website opens through Hydra's secure tunnel — invisible from outside"),
            t(en, "Создадим владельца с надёжным логином и паролем, установим ноду (ядро Xray) и подключим её", "Create the owner with a strong login and password, install a node (Xray core) and connect it"),
            t(en, "Подключения создаются кнопкой «Создать подключение» или на сайте панели", "Create connections with the “Create connection” button or on the panel website"),
        )
        ServerKind.PANEL_NEXORA -> listOf(
            fmt(t(en, "Скачаем официальный установщик %s закреплённой версии и проверим его SHA-256", "Download the pinned official %s installer and verify its SHA-256"), kind.panel!!.title),
            t(en, "Установим панель, создадим владельца и долговременный API-токен", "Install the panel, create its owner and a long-lived API token"),
            t(en, "Панель будет доступна только через защищённый SSH-туннель Hydra", "The panel will only be available through Hydra's secure SSH tunnel"),
            t(en, "Пользователей, подписки и ноды можно добавить на карточке сервера", "Users, subscriptions and nodes can be added from the server card"),
        )
        ServerKind.PANEL_WDTT -> listOf(
            t(en, "Проверим, что на сервере Debian, Ubuntu, CentOS/RHEL или Arch с systemd — иначе установка не начнётся", "Check that the server runs Debian, Ubuntu, CentOS/RHEL or Arch with systemd — otherwise installation does not start"),
            t(en, "Скачаем сервер WDTT из релиза Hydra и закреплённый установщик апстрима, сверим оба SHA-256", "Download the WDTT server from the Hydra release and the pinned upstream installer, and verify both SHA-256"),
            t(en, "Установим сервер официальным установщиком и придумаем надёжный пароль подключения", "Install the server with the official installer and invent a strong connection password"),
            t(en, "Добавим готовое подключение WDTT в «Серверы» — останется нажать «Подключить»; адрес админ-панели и токен покажем на карточке сервера", "Add a ready WDTT connection to “Servers” — you only need to tap “Connect”; the admin panel address and token are shown on the server card"),
        )
        ServerKind.PANEL_ADGUARD -> listOf(
            t(en, "Скачаем закреплённый выпуск с GitHub и сверим SHA-256 архива", "Download the pinned release from GitHub and verify the archive's SHA-256"),
            t(en, "Освободим порт 53 (отключим системную DNS-заглушку, если она есть) и запустим службу", "Free port 53 (turn off the system DNS stub, if any) and start the service"),
            t(en, "Настроим DNS-сервер без мастера: без DHCP, сайт — только через туннель Hydra; придумаем логин и пароль администратора", "Set up the DNS server without the wizard: no DHCP, website only through Hydra's tunnel; invent the admin login and password"),
            t(en, "Укажите адрес сервера как DNS в настройках устройств — реклама и трекеры будут блокироваться", "Set the server address as DNS in your devices' settings — ads and trackers will be blocked"),
        )
        ServerKind.ADGUARD_TLS -> listOfNotNull(
            t(en, "Проверим, что домен указывает на этот сервер и что порты для шифрованного DNS свободны", "Check that the domain points to this server and that the encrypted DNS ports are free"),
            t(en, "Скачаем закреплённый выпуск программы для сертификатов с GitHub и сверим его SHA-256", "Download the pinned certificate tool release from GitHub and verify its SHA-256"),
            t(en, "Выпускаем настоящий сертификат Let's Encrypt: через Cloudflare по токену (он хранится на сервере файлом, доступным только root) или по проверке через сайт (порт 80 должен быть доступен из интернета)", "Issue a real Let's Encrypt certificate: through Cloudflare by token (stored on the server as a root-only file) or over the HTTP check (port 80 must be reachable from the Internet)"),
            t(en, "Включим в AdGuard Home только выбранные вами службы: DoH, DoT или DNS-over-QUIC", "Enable in AdGuard Home only the services you selected: DoH, DoT or DNS-over-QUIC"),
            t(en, "Настроим автоматическое продление сертификата — раз в сутки, без вашего участия", "Set up automatic certificate renewal — daily, without your involvement"),
            if (openFirewall) t(en, "Откроем порты выбранных служб в файрволе сервера", "Open the ports of the selected services in the server firewall") else null,
        )
        ServerKind.SLIPSTREAM -> listOfNotNull(
            t(en, "Проверим, что на сервере Debian, Ubuntu, CentOS/RHEL или Arch с systemd — иначе установка не начнётся", "Check that the server runs Debian, Ubuntu, CentOS/RHEL or Arch with systemd — otherwise installation does not start"),
            t(en, "Скачаем сервер Slipstream и исходники маленького прокси с GitHub и сверим их SHA-256", "Download the Slipstream server and the small proxy sources from GitHub and verify their SHA-256"),
            t(en, "Соберём прокси и выпустим для сервера собственный сертификат", "Build the proxy and issue the server its own certificate"),
            t(en, "Запустим сервер: он принимает соединения через DNS для вашего домена", "Start the server: it receives connections over DNS for your domain"),
            if (openFirewall) t(en, "Откроем нужный порт в защите сервера", "Open the needed port in the server firewall") else null,
            t(en, "Добавим готовое подключение Slipstream в «Серверы» — им можно пользоваться на компьютере с Linux", "Add a ready Slipstream connection to “Servers” — it works on a Linux computer"),
        )
        ServerKind.PANEL_HIDDIFY -> listOf(
            t(en, "Проверим, что на сервере Ubuntu 22 или новее — иначе установка не начнётся", "Check that the server runs Ubuntu 22 or newer — otherwise installation does not start"),
            fmt(t(en, "Скачаем официальный выпуск %s закреплённой версии и проверим его SHA-256", "Download the pinned official %s release and verify its SHA-256"), kind.panel!!.title),
            t(en, "Установим панель (несколько минут) и выключим её автообновление, чтобы версия не менялась сама", "Install the panel (a few minutes) and turn off its auto-update so the version does not change by itself"),
            t(en, "Адрес сайта панели покажем на карточке сервера; пользователей и подключения заведёте на сайте панели", "The panel website address is shown on the server card; you create users and connections on the panel website"),
        )
        ServerKind.PANEL_PASARGUARD -> listOf(
            fmt(t(en, "Поставим Docker, если его нет, и официальные установщики %s закреплённой версии", "Install Docker if missing and the official %s installers of a pinned version"), kind.panel!!.title),
            t(en, "Установим панель и ноду (ядро Xray) на этом сервере", "Install the panel and a node (Xray core) on this server"),
            t(en, "Создадим владельца панели с надёжным логином и паролем и подключим ноду", "Create the panel owner with a strong login and password and connect the node"),
            t(en, "Панель будет видна только через защищённый туннель Hydra — снаружи её не найти", "The panel is reachable only through Hydra's secure tunnel — invisible from outside"),
            t(en, "Подключения создаются кнопкой «Создать подключение» или на сайте панели", "Create connections with the “Create connection” button or on the panel website"),
        )
    }

    /** Рекомендация по умолчанию: что поставить, если человек не знает. */
    fun recommendation(kind: ServerKind, en: Boolean = false): String = recommendation(kind, lang(en))

    fun recommendation(kind: ServerKind, en: UiLang): String = when (kind) {
        ServerKind.AMNEZIAWG -> t(en, "Рекомендуем: самый простой путь к своему VPN. Подойдёт большинству.", "Recommended: the simplest way to your own VPN. Fits most people.")
        ServerKind.OPENFLUX -> t(en, "Для опытных: обходит блокировки через сервисы вроде Яндекс Документов.", "For experienced users: bypasses blocking through services like Yandex Docs.")
        ServerKind.PANEL_3XUI -> t(en, "Для тех, кто хочет сам управлять пользователями на сайте-панели.", "For those who want to manage users on a panel website.")
        ServerKind.PANEL_SUI, ServerKind.PANEL_XUI -> t(en, "Если вы привыкли к этой панели: всё управление — на её сайте.", "If you are used to this panel: everything is managed on its website.")
        ServerKind.PANEL_REMNAWAVE -> t(en, "Современная панель: пользователи, отряды, лимиты, подписки — на её сайте. Ставится в Docker.", "A modern panel: users, squads, limits, subscriptions on its website. Runs in Docker.")
        ServerKind.PANEL_PASARGUARD -> t(en, "Наследник Marzban: пользователи, группы, лимиты — на сайте панели. Ставится в Docker.", "Marzban's successor: users, groups, limits on the panel website. Runs in Docker.")
        ServerKind.PANEL_NEXORA -> t(en, "Современная панель со стабильным API: пользователи, подписки и установка нод.", "A modern panel with a stable API: users, subscriptions and node installation.")
        ServerKind.PANEL_HIDDIFY -> t(en, "Панель со многими протоколами для телефона и компьютера. Ставится только на Ubuntu 22 или новее; управляется на своём сайте.", "A panel with many protocols for phones and computers. Installs only on Ubuntu 22 or newer; managed on its own website.")
        ServerKind.PANEL_WDTT -> t(en, "Своя звезда WDTT для встроенного клиента qWDTT: готовое подключение появится в «Серверах» сразу после установки.", "Your own WDTT star for the built-in qWDTT client: a ready connection appears in “Servers” right after installation.")
        ServerKind.SLIPSTREAM -> t(en, "Свой сервер Slipstream: туннель выглядит как обычные запросы DNS. Подключаться можно с компьютера на Linux — для этого домен нужно заранее направить на сервер.", "Your own Slipstream server: the tunnel looks like ordinary DNS requests. Connect from a Linux computer — point the domain at the server first.")
        ServerKind.PANEL_ADGUARD -> t(en, "Свой DNS-сервер, который блокирует рекламу и трекеры для всех устройств дома. Не VPN: работает как отдельная служба на сервере.", "Your own DNS server that blocks ads and trackers for every device at home. Not a VPN: it runs as a separate service on the server.")
        ServerKind.ADGUARD_TLS -> t(en, "Настоящий сертификат для DNS на своём домене: устройства могут обращаться к своему AdGuard по шифрованному каналу.", "A real certificate for DNS on your own domain: devices can reach your own AdGuard over an encrypted channel.")
    }
}
