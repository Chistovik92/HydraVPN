package ru.gidravpn.hydra.proservers

/** Язык простых текстов «Моих серверов» (0.8.1-rc2: кроме русского и английского — украинский, персидский, китайский). */
enum class UiLang {
    RU, EN, UK, FA, ZH;

    companion object {
        /** По языку системы/приложения (`ru`, `uk`, `fa`, `zh`, `zh-CN`…); остальные — английский. */
        fun of(tag: String?): UiLang = when (tag.orEmpty().lowercase().substringBefore('-').substringBefore('_')) {
            "ru" -> RU; "uk" -> UK; "fa" -> FA; "zh" -> ZH; else -> EN
        }
    }
}

/**
 * Переводы простых текстов на uk/fa/zh (0.8.1-rc2). Ключ — английский текст из [FriendlyText]; `%s` — подстановки.
 * Нет перевода — показывается английский (тест `FriendlyTextTest` следит, чтобы переводы были у всех фраз).
 */
object FriendlyI18n {
    val translations: Map<String, Array<String>> get() = T

    fun tr(lang: UiLang, en: String): String? = when (lang) {
        UiLang.UK -> T[en]?.get(0)
        UiLang.FA -> T[en]?.get(1)
        UiLang.ZH -> T[en]?.get(2)
        else -> null
    }

    private val T: Map<String, Array<String>> = mapOf(
        // ---------------------------------------------------------------- ошибки
        "The server looks different from last time" to arrayOf(
            "Сервер виглядає інакше, ніж минулого разу",
            "سرور با دفعهٔ قبل فرق دارد",
            "服务器与上次看起来不一样"),
        "This happens when a server is reinstalled. If you did not reinstall it, stop: the connection may be intercepted. If you did, remove the server from the list and add it again." to arrayOf(
            "Так буває, якщо сервер перевстановили. Якщо ви його не перевстановлювали — не продовжуйте: можливо, з'єднання перехоплюють. Якщо перевстановлювали — видаліть сервер зі списку й додайте його знову.",
            "این اتفاق وقتی می‌افتد که سرور دوباره نصب شده باشد. اگر آن را دوباره نصب نکرده‌اید، ادامه ندهید: ممکن است اتصال شنود شود. اگر نصب کرده‌اید، سرور را از فهرست حذف کنید و دوباره اضافه کنید.",
            "服务器重装后会出现这种情况。如果您没有重装过，请停止：连接可能被拦截。如果重装过，请从列表中删除该服务器并重新添加。"),
        "The server did not accept the login or password" to arrayOf(
            "Сервер не прийняв логін або пароль",
            "سرور نام کاربری یا رمز عبور را نپذیرفت",
            "服务器不接受用户名或密码"),
        "Check the password from the hosting email: better to copy it than to type it. The user is usually root. If you changed the password in the hosting panel, enter the new one." to arrayOf(
            "Перевірте пароль із листа хостингу: краще скопіювати його, а не вводити вручну. Ім'я користувача зазвичай root. Якщо пароль змінювали в панелі хостингу — введіть новий.",
            "رمز عبور را از ایمیل هاستینگ بررسی کنید: بهتر است آن را کپی کنید تا اینکه تایپ کنید. نام کاربری معمولاً root است. اگر رمز را در پنل هاستینگ تغییر داده‌اید، رمز جدید را وارد کنید.",
            "请核对主机商邮件中的密码：最好复制而不是手动输入。用户名通常是 root。如果您在主机面板中改过密码，请输入新密码。"),
        "The server did not answer in time" to arrayOf(
            "Сервер не відповів вчасно",
            "سرور به‌موقع پاسخ نداد",
            "服务器没有及时响应"),
        "Check that the server is on and the address is correct. Sometimes the hosting firewall blocks access: open port 22 (SSH) in the hosting panel or contact their support." to arrayOf(
            "Перевірте, що сервер увімкнений і адресу введено правильно. Іноді доступ закриває файрвол хостингу — відкрийте в панелі хостингу порт 22 (SSH) або зверніться до підтримки.",
            "بررسی کنید که سرور روشن است و نشانی درست وارد شده. گاهی فایروال هاستینگ دسترسی را می‌بندد: پورت 22 (SSH) را در پنل هاستینگ باز کنید یا با پشتیبانی تماس بگیرید.",
            "请确认服务器已开机且地址正确。有时主机商的防火墙会阻止访问：请在主机面板中开放 22 端口（SSH）或联系其客服。"),
        "The server refused the connection" to arrayOf(
            "Сервер відмовив у з'єднанні",
            "سرور اتصال را رد کرد",
            "服务器拒绝了连接"),
        "Remote login is off on the server or the port is wrong. It is usually port 22. Check the address and port in the hosting email." to arrayOf(
            "На сервері не ввімкнено віддалений вхід або вказано неправильний порт. Зазвичай це порт 22. Перевірте адресу й порт у листі хостингу.",
            "ورود از راه دور روی سرور خاموش است یا پورت اشتباه است. معمولاً پورت 22 است. نشانی و پورت را در ایمیل هاستینگ بررسی کنید.",
            "服务器未开启远程登录，或端口不对。通常是 22 端口。请核对主机商邮件中的地址和端口。"),
        "Could not find this address" to arrayOf(
            "Не вдалося знайти таку адресу",
            "این نشانی پیدا نشد",
            "找不到这个地址"),
        "Check the address for typos and spaces. It looks like four numbers separated by dots, for example 203.0.113.5." to arrayOf(
            "Перевірте, що адресу введено без помилок і пробілів. Вона має вигляд чотирьох чисел через крапки, наприклад 203.0.113.5.",
            "نشانی را از نظر غلط تایپی و فاصله بررسی کنید. شبیه چهار عدد است که با نقطه جدا شده‌اند، مثلاً 203.0.113.5.",
            "请检查地址是否有错字或空格。它看起来像用点分隔的四个数字，例如 203.0.113.5。"),
        "No internet connection" to arrayOf(
            "Немає підключення до інтернету",
            "اتصال اینترنت وجود ندارد",
            "没有网络连接"),
        "Check the internet on this device. If another VPN or proxy is on, turn it off and try again." to arrayOf(
            "Перевірте інтернет на цьому пристрої. Якщо ввімкнено інший VPN або проксі — вимкніть його й повторіть.",
            "اینترنت این دستگاه را بررسی کنید. اگر VPN یا پروکسی دیگری روشن است، آن را خاموش کنید و دوباره امتحان کنید.",
            "请检查本设备的网络。如果开着其他 VPN 或代理，请关闭后重试。"),
        "Could not agree on encryption" to arrayOf(
            "Не вдалося домовитися про шифрування",
            "توافق روی رمزنگاری ممکن نشد",
            "无法协商加密方式"),
        "The server is too old or very strict. Tap “Copy details” and send it to us — we will tell you what to do." to arrayOf(
            "Сервер надто старий або налаштований дуже суворо. Натисніть «Скопіювати подробиці» й надішліть нам — підкажемо, що робити.",
            "سرور خیلی قدیمی است یا خیلی سخت‌گیرانه تنظیم شده. «کپی جزئیات» را بزنید و برای ما بفرستید — می‌گوییم چه کنید.",
            "服务器太旧或设置过于严格。请点击“复制详情”并发送给我们——我们会告诉您怎么做。"),
        "The downloaded file is damaged" to arrayOf(
            "Завантажений файл пошкоджено",
            "فایل دانلودشده خراب است",
            "下载的文件已损坏"),
        "For your safety the installation was stopped. Try again; if it repeats, the problem is the network or the hosting." to arrayOf(
            "Задля вашої безпеки встановлення зупинено. Спробуйте ще раз; якщо помилка повторюється — проблема в мережі або в хостингу.",
            "برای امنیت شما نصب متوقف شد. دوباره امتحان کنید؛ اگر تکرار شد، مشکل از شبکه یا هاستینگ است.",
            "为了您的安全，安装已停止。请重试；如果反复出现，问题出在网络或主机商。"),
        "The server could not download the files" to arrayOf(
            "Сервер не зміг завантажити потрібні файли",
            "سرور نتوانست فایل‌ها را دانلود کند",
            "服务器无法下载所需文件"),
        "The server has no internet or cannot reach GitHub. Check it in the hosting panel or ask their support." to arrayOf(
            "Сервер не виходить в інтернет або GitHub для нього недоступний. Перевірте це в панелі хостингу або напишіть до їхньої підтримки.",
            "سرور به اینترنت دسترسی ندارد یا به GitHub نمی‌رسد. این را در پنل هاستینگ بررسی کنید یا از پشتیبانی آن‌ها بپرسید.",
            "服务器无法上网或无法访问 GitHub。请在主机面板中检查，或咨询其客服。"),
        "This port is already in use" to arrayOf(
            "Цей порт уже зайнятий",
            "این پورت از قبل در حال استفاده است",
            "该端口已被占用"),
        "Open “Advanced” and choose another port, for example 443 or any from 20000 to 60000." to arrayOf(
            "Відкрийте «Додатково» й виберіть інший порт, наприклад 443 або будь-який від 20000 до 60000.",
            "«پیشرفته» را باز کنید و پورت دیگری انتخاب کنید، مثلاً 443 یا هر عددی از 20000 تا 60000.",
            "打开“高级”并选择其他端口，例如 443，或 20000 到 60000 之间的任意端口。"),
        "Could not reach the panel" to arrayOf(
            "Не вдалося зв'язатися з панеллю",
            "اتصال به پنل ممکن نشد",
            "无法连接到面板"),
        "The panel port is probably closed by the hosting firewall. Open it in the hosting panel or manage the panel through its website." to arrayOf(
            "Найімовірніше, порт панелі закритий файрволом хостингу. Відкрийте цей порт у панелі хостингу або керуйте панеллю через її сайт.",
            "احتمالاً پورت پنل را فایروال هاستینگ بسته است. آن را در پنل هاستینگ باز کنید یا پنل را از طریق وب‌سایتش مدیریت کنید.",
            "面板端口可能被主机商的防火墙关闭了。请在主机面板中开放它，或通过面板网站进行管理。"),
        "3x-ui is already on this server" to arrayOf(
            "На сервері вже є 3x-ui",
            "3x-ui از قبل روی این سرور نصب است",
            "该服务器上已经安装了 3x-ui"),
        "No need to install it again. Open its website and create a user there." to arrayOf(
            "Повторно встановлювати її не потрібно. Відкрийте її сайт і створіть користувача там.",
            "نیازی به نصب دوباره نیست. وب‌سایت آن را باز کنید و کاربر را همان‌جا بسازید.",
            "无需再次安装。打开它的网站并在那里创建用户。"),
        "Could not get a certificate for the panel" to arrayOf(
            "Не вдалося отримати сертифікат для панелі",
            "گرفتن گواهی برای پنل ممکن نشد",
            "无法为面板获取证书"),
        "The certificate needs port 80 open from outside. Open it in the hosting panel (or turn off its firewall) and tap “Enable HTTPS” again. The panel keeps working without encryption for now." to arrayOf(
            "Для сертифіката потрібен відкритий ззовні порт 80. Відкрийте його в панелі хостингу (або вимкніть там файрвол) і натисніть «Увімкнути HTTPS» ще раз. Поки що панель працює без шифрування.",
            "گواهی به پورت 80 باز از بیرون نیاز دارد. آن را در پنل هاستینگ باز کنید (یا فایروال آن را خاموش کنید) و دوباره «فعال‌سازی HTTPS» را بزنید. فعلاً پنل بدون رمزنگاری کار می‌کند.",
            "证书需要从外部可访问的 80 端口。请在主机面板中开放它（或关闭其防火墙），然后再次点击“启用 HTTPS”。面板暂时继续以不加密方式工作。"),
        "Could not open the secure tunnel to the panel" to arrayOf(
            "Не вдалося відкрити захищений тунель до панелі",
            "باز کردن تونل امن به پنل ممکن نشد",
            "无法打开到面板的安全隧道"),
        "The panel is closed from outside, so Hydra opens it through the server. Check that the server is on and the sign-in data is correct, then try again." to arrayOf(
            "Панель закрита ззовні, тому Hydra відкриває її через сервер. Перевірте, що сервер увімкнений і дані входу правильні, і спробуйте ще раз.",
            "پنل از بیرون بسته است، پس Hydra آن را از طریق سرور باز می‌کند. بررسی کنید سرور روشن است و اطلاعات ورود درست است، سپس دوباره امتحان کنید.",
            "面板已对外关闭，因此 Hydra 通过服务器打开它。请确认服务器已开机且登录信息正确，然后重试。"),
        "Something went wrong" to arrayOf(
            "Щось пішло не так",
            "مشکلی پیش آمد",
            "出了点问题"),
        "Tap “Copy details” and send it to us. The installation was stopped, nothing extra is left on the server." to arrayOf(
            "Натисніть «Скопіювати подробиці» й надішліть нам — розберемося. Встановлення зупинено, нічого зайвого на сервері не лишилося.",
            "«کپی جزئیات» را بزنید و برای ما بفرستید. نصب متوقف شد و چیز اضافه‌ای روی سرور نمانده است.",
            "请点击“复制详情”并发送给我们。安装已停止，服务器上没有留下多余的东西。"),

        // ---------------------------------------------------------------- проверка сервера
        "Suitable system: %s (%s)" to arrayOf(
            "Відповідна система: %s (%s)",
            "سیستم مناسب: %s (%s)",
            "系统合适：%s（%s）"),
        "Linux on a regular processor is needed. Debian and Ubuntu work best." to arrayOf(
            "Потрібен Linux на звичайному процесорі. Найкраще підходять Debian і Ubuntu.",
            "به لینوکس روی پردازندهٔ معمولی نیاز است. Debian و Ubuntu بهترین گزینه‌اند.",
            "需要运行在普通处理器上的 Linux。Debian 和 Ubuntu 最合适。"),
        "Administrator rights are available" to arrayOf(
            "Є права адміністратора",
            "دسترسی مدیر وجود دارد",
            "具有管理员权限"),
        "Sign in as user root — its password is in the hosting email." to arrayOf(
            "Увійдіть як користувач root — його пароль є в листі хостингу.",
            "با کاربر root وارد شوید — رمز آن در ایمیل هاستینگ است.",
            "请以 root 用户登录——其密码在主机商邮件中。"),
        "The system is modern (supports background services)" to arrayOf(
            "Система сучасна (підтримує фонові служби)",
            "سیستم به‌روز است (از سرویس‌های پس‌زمینه پشتیبانی می‌کند)",
            "系统足够新（支持后台服务）"),
        "When renting, choose a newer system: Debian 10+ or Ubuntu 20.04+." to arrayOf(
            "Під час оренди виберіть новішу систему: Debian 10+ або Ubuntu 20.04+.",
            "هنگام اجاره، سیستم جدیدتری انتخاب کنید: Debian 10+ یا Ubuntu 20.04+.",
            "租用时请选择较新的系统：Debian 10+ 或 Ubuntu 20.04+。"),
        "The needed port is free" to arrayOf(
            "Потрібний порт вільний",
            "پورت لازم آزاد است",
            "所需端口空闲"),
        "The port is used by another program. Open “Advanced” and pick another." to arrayOf(
            "Порт уже зайнятий іншою програмою. Відкрийте «Додатково» й виберіть інший.",
            "پورت را برنامهٔ دیگری استفاده می‌کند. «پیشرفته» را باز کنید و پورت دیگری انتخاب کنید.",
            "该端口被其他程序占用。打开“高级”并选择其他端口。"),
        "The server can reach the internet" to arrayOf(
            "Сервер виходить в інтернет",
            "سرور به اینترنت دسترسی دارد",
            "服务器可以访问互联网"),
        "The server cannot download files. Contact your hosting support." to arrayOf(
            "Сервер не може завантажувати файли. Зверніться до підтримки хостингу.",
            "سرور نمی‌تواند فایل دانلود کند. با پشتیبانی هاستینگ تماس بگیرید.",
            "服务器无法下载文件。请联系主机商客服。"),

        // ---------------------------------------------------------------- план установки
        "Download the VPN program to the server (we verify the files are intact)" to arrayOf(
            "Завантажимо на сервер програму VPN (перевіримо, що файли не пошкоджені)",
            "برنامهٔ VPN را روی سرور دانلود می‌کنیم (سالم بودن فایل‌ها را بررسی می‌کنیم)",
            "将 VPN 程序下载到服务器（会校验文件是否完整）"),
        "Create keys and settings — they are kept on your device and as a copy on the server itself (admin only)" to arrayOf(
            "Створимо ключі й налаштування — вони зберігаються на вашому пристрої та копією на самому сервері (лише для адміністратора)",
            "کلیدها و تنظیمات را می‌سازیم — روی دستگاه شما و یک نسخه روی خود سرور (فقط برای مدیر) نگه داشته می‌شوند",
            "生成密钥和设置——保存在您的设备上，并在服务器上保留一份副本（仅管理员可见）"),
        "Turn on traffic forwarding so the server can let devices out to the internet" to arrayOf(
            "Увімкнемо пересилання трафіку, щоб сервер міг випускати пристрої в інтернет",
            "ارسال ترافیک را روشن می‌کنیم تا سرور بتواند دستگاه‌ها را به اینترنت برساند",
            "开启流量转发，让服务器能把设备连到互联网"),
        "Set up autostart: the VPN keeps working after a server reboot" to arrayOf(
            "Налаштуємо автозапуск: VPN працюватиме після перезавантаження сервера",
            "اجرای خودکار را تنظیم می‌کنیم: VPN بعد از راه‌اندازی دوبارهٔ سرور هم کار می‌کند",
            "设置自动启动：服务器重启后 VPN 继续工作"),
        "Open the needed port in the server firewall" to arrayOf(
            "Відкриємо потрібний порт у захисті сервера",
            "پورت لازم را در فایروال سرور باز می‌کنیم",
            "在服务器防火墙中开放所需端口"),
        "Check that the VPN started and add the ready connection to “Servers”" to arrayOf(
            "Перевіримо, що VPN запустився, і додамо готове підключення в «Сервери»",
            "بررسی می‌کنیم VPN اجرا شده و اتصال آماده را به «سرورها» اضافه می‌کنیم",
            "检查 VPN 是否已启动，并将现成的连接添加到“服务器”"),
        "Download the official OpenFlux node installer and verify it" to arrayOf(
            "Завантажимо офіційний інсталятор вузла OpenFlux і перевіримо його справжність",
            "نصب‌کنندهٔ رسمی گره OpenFlux را دانلود و اصالت آن را بررسی می‌کنیم",
            "下载官方 OpenFlux 节点安装程序并校验"),
        "Install the node and set up autostart" to arrayOf(
            "Встановимо вузол і налаштуємо автозапуск",
            "گره را نصب و اجرای خودکار را تنظیم می‌کنیم",
            "安装节点并设置自动启动"),
        "Pick a free port" to arrayOf(
            "Виберемо вільний порт",
            "یک پورت آزاد انتخاب می‌کنیم",
            "选择一个空闲端口"),
        "Check the node started and show the ready connection link" to arrayOf(
            "Перевіримо, що вузол запустився, і покажемо готове посилання для підключення",
            "بررسی می‌کنیم گره اجرا شده و پیوند اتصال آماده را نشان می‌دهیم",
            "检查节点是否已启动，并显示现成的连接链接"),
        "Download the official 3x-ui panel of the stated version" to arrayOf(
            "Завантажимо офіційну панель 3x-ui зазначеної версії",
            "پنل رسمی 3x-ui با نسخهٔ ذکرشده را دانلود می‌کنیم",
            "下载指定版本的官方 3x-ui 面板"),
        "Install it and generate a strong login and password" to arrayOf(
            "Встановимо її та придумаємо надійний логін і пароль",
            "آن را نصب می‌کنیم و نام کاربری و رمز عبور قوی می‌سازیم",
            "安装它并生成强用户名和密码"),
        "Create the first user and a ready connection (VLESS + Reality)" to arrayOf(
            "Створимо першого користувача й готове підключення (VLESS + Reality)",
            "اولین کاربر و یک اتصال آماده (VLESS + Reality) می‌سازیم",
            "创建第一个用户和现成的连接（VLESS + Reality）"),
        "Add this connection to “Servers” — you only need to tap “Connect”" to arrayOf(
            "Додамо це підключення в «Сервери» — залишиться натиснути «Підключити»",
            "این اتصال را به «سرورها» اضافه می‌کنیم — فقط کافی است «اتصال» را بزنید",
            "将此连接添加到“服务器”——您只需点击“连接”"),
        "Download the official %s panel of the stated version" to arrayOf(
            "Завантажимо офіційну панель %s зазначеної версії",
            "پنل رسمی %s با نسخهٔ ذکرشده را دانلود می‌کنیم",
            "下载指定版本的官方 %s 面板"),
        "Install it and set a strong login, password and a random panel address" to arrayOf(
            "Встановимо її та задамо надійний логін, пароль і випадкову адресу панелі",
            "آن را نصب می‌کنیم و نام کاربری، رمز عبور قوی و نشانی تصادفی پنل را تنظیم می‌کنیم",
            "安装它并设置强用户名、密码和随机的面板地址"),
        "Check that the panel opens" to arrayOf(
            "Перевіримо, що панель відкривається",
            "بررسی می‌کنیم پنل باز می‌شود",
            "检查面板能否打开"),
        "You create users and connections on the panel website — the “Open panel” button" to arrayOf(
            "Користувачів і підключення ви створите на сайті панелі — кнопка «Відкрити панель»",
            "کاربران و اتصال‌ها را در وب‌سایت پنل می‌سازید — دکمهٔ «باز کردن پنل»",
            "用户和连接请在面板网站上创建——点击“打开面板”按钮"),
        "Get a free certificate so the panel opens over HTTPS" to arrayOf(
            "Отримаємо безкоштовний сертифікат, щоб панель відкривалася по HTTPS",
            "یک گواهی رایگان می‌گیریم تا پنل با HTTPS باز شود",
            "获取免费证书，让面板通过 HTTPS 打开"),

        // ---------------------------------------------------------------- рекомендации
        "Recommended: the simplest way to your own VPN. Fits most people." to arrayOf(
            "Рекомендуємо: найпростіший шлях до свого VPN. Підійде більшості.",
            "پیشنهاد ما: ساده‌ترین راه برای VPN شخصی. برای بیشتر افراد مناسب است.",
            "推荐：拥有自己 VPN 的最简单方式，适合大多数人。"),
        "For experienced users: bypasses blocking through services like Yandex Docs." to arrayOf(
            "Для досвідчених: обходить блокування через сервіси на кшталт Яндекс Документів.",
            "برای کاربران باتجربه: از طریق سرویس‌هایی مثل Yandex Docs از مسدودسازی عبور می‌کند.",
            "适合有经验的用户：通过 Yandex 文档等服务绕过封锁。"),
        "For those who want to manage users on a panel website." to arrayOf(
            "Для тих, хто хоче сам керувати користувачами на сайті-панелі.",
            "برای کسانی که می‌خواهند کاربران را در وب‌سایت پنل مدیریت کنند.",
            "适合想在面板网站上自行管理用户的人。"),
        "If you are used to this panel: everything is managed on its website." to arrayOf(
            "Якщо ви звикли до цієї панелі: усе керування — на її сайті.",
            "اگر به این پنل عادت دارید: همهٔ مدیریت در وب‌سایت آن است.",
            "如果您习惯使用这个面板：所有管理都在其网站上进行。"),
        // ---------------------------------------------------------------- PasarGuard и Remnawave (0.8.2-a3)
        "Install Docker if missing and the official %s installers of a pinned version" to arrayOf(
            "Встановимо Docker, якщо його немає, і офіційні інсталятори %s закріпленої версії",
            "در صورت نبود Docker را نصب می‌کنیم و نصب‌کننده‌های رسمی %s با نسخهٔ ثابت را",
            "如未安装则安装 Docker，以及固定版本的 %s 官方安装程序"),
        "Install the panel and a node (Xray core) on this server" to arrayOf(
            "Встановимо панель і ноду (ядро Xray) на цьому сервері",
            "پنل و یک نود (هستهٔ Xray) را روی همین سرور نصب می‌کنیم",
            "在此服务器上安装面板和节点（Xray 内核）"),
        "Create the panel owner with a strong login and password and connect the node" to arrayOf(
            "Створимо власника панелі з надійним логіном і паролем та підключимо ноду",
            "مالک پنل را با نام کاربری و رمز قوی می‌سازیم و نود را وصل می‌کنیم",
            "以强用户名和密码创建面板所有者并连接节点"),
        "The panel is reachable only through Hydra's secure tunnel — invisible from outside" to arrayOf(
            "Панель буде доступна лише через захищений тунель Hydra — ззовні її не знайти",
            "پنل فقط از طریق تونل امن Hydra در دسترس است — از بیرون دیده نمی‌شود",
            "面板只能通过 Hydra 的安全隧道访问——外部无法发现"),
        "Create connections with the “Create connection” button or on the panel website" to arrayOf(
            "Підключення створюються кнопкою «Створити підключення» або на сайті панелі",
            "اتصال‌ها با دکمهٔ «ساخت اتصال» یا در وب‌سایت پنل ساخته می‌شوند",
            "可通过“创建连接”按钮或在面板网站上创建连接"),
        "Install Docker if missing and the %s panel of a pinned version (database and cache in containers)" to arrayOf(
            "Встановимо Docker, якщо його немає, і панель %s закріпленої версії (база й кеш — у контейнерах)",
            "در صورت نبود Docker را نصب می‌کنیم و پنل %s با نسخهٔ ثابت (پایگاه داده و کش در کانتینرها)",
            "如未安装则安装 Docker，以及固定版本的 %s 面板（数据库和缓存在容器中）"),
        "Add a small proxy so the panel website opens through Hydra's secure tunnel — invisible from outside" to arrayOf(
            "Додамо невеликий проксі, щоб сайт панелі відкривався через захищений тунель Hydra — ззовні її не знайти",
            "یک پروکسی کوچک اضافه می‌کنیم تا سایت پنل از طریق تونل امن Hydra باز شود — از بیرون دیده نمی‌شود",
            "添加一个小型代理，让面板网站通过 Hydra 的安全隧道打开——外部无法发现"),
        "Create the owner with a strong login and password, install a node (Xray core) and connect it" to arrayOf(
            "Створимо власника з надійним логіном і паролем, встановимо ноду (ядро Xray) і підключимо її",
            "مالک را با نام کاربری و رمز قوی می‌سازیم، یک نود (هستهٔ Xray) نصب و وصل می‌کنیم",
            "以强用户名和密码创建所有者，安装节点（Xray 内核）并连接"),
        "Marzban's successor: users, groups, limits on the panel website. Runs in Docker." to arrayOf(
            "Наступник Marzban: користувачі, групи, ліміти — на сайті панелі. Працює в Docker.",
            "جانشین Marzban: کاربران، گروه‌ها و محدودیت‌ها در وب‌سایت پنل. در Docker اجرا می‌شود.",
            "Marzban 的继任者：用户、分组、限额都在面板网站上。运行在 Docker 中。"),
        "A modern panel: users, squads, limits, subscriptions on its website. Runs in Docker." to arrayOf(
            "Сучасна панель: користувачі, загони, ліміти, підписки — на її сайті. Працює в Docker.",
            "یک پنل مدرن: کاربران، گروه‌ها، محدودیت‌ها و اشتراک‌ها در وب‌سایت آن. در Docker اجرا می‌شود.",
            "现代面板：用户、小队、限额、订阅都在其网站上。运行在 Docker 中。"),
        "Download the pinned official %s installer and verify its SHA-256" to arrayOf(
            "Завантажимо офіційний інсталятор %s закріпленої версії та перевіримо його SHA-256",
            "نصب‌کنندهٔ رسمی %s با نسخهٔ ثابت را دانلود و SHA-256 آن را بررسی می‌کنیم",
            "下载固定版本的 %s 官方安装程序并验证其 SHA-256"),
        "Install the panel, create its owner and a long-lived API token" to arrayOf(
            "Встановимо панель, створимо її власника та довготривалий API-токен",
            "پنل را نصب می‌کنیم، مالک آن و یک توکن API بلندمدت می‌سازیم",
            "安装面板，创建所有者和长期有效的 API 令牌"),
        "The panel will only be available through Hydra's secure SSH tunnel" to arrayOf(
            "Панель буде доступна лише через захищений SSH-тунель Hydra",
            "پنل فقط از طریق تونل امن SSH در Hydra در دسترس خواهد بود",
            "面板只能通过 Hydra 的安全 SSH 隧道访问"),
        "Users, subscriptions and nodes can be added from the server card" to arrayOf(
            "Користувачів, підписки та ноди можна додати з картки сервера",
            "کاربران، اشتراک‌ها و نودها را می‌توان از کارت سرور افزود",
            "可以从服务器卡片添加用户、订阅和节点"),
        "A modern panel with a stable API: users, subscriptions and node installation." to arrayOf(
            "Сучасна панель зі стабільним API: користувачі, підписки та встановлення нод.",
            "پنلی مدرن با API پایدار: کاربران، اشتراک‌ها و نصب نود.",
            "拥有稳定 API 的现代面板：用户、订阅和节点安装。"),
        // ------------------------------------------------------------------------------------------------ Сервер WDTT (0.8.6-b)
        "Check that the server runs Debian, Ubuntu, CentOS/RHEL or Arch with systemd — otherwise installation does not start" to arrayOf(
            "Перевіримо, що на сервері Debian, Ubuntu, CentOS/RHEL або Arch із systemd — інакше встановлення не почнеться",
            "بررسی می‌کنیم که سرور Debian، Ubuntu، CentOS/RHEL یا Arch با systemd داشته باشد — در غیر این صورت نصب آغاز نمی‌شود",
            "检查服务器运行 Debian、Ubuntu、CentOS/RHEL 或 Arch 且带有 systemd——否则不会开始安装"),
        "Download the WDTT server from the Hydra release and the pinned upstream installer, and verify both SHA-256" to arrayOf(
            "Завантажимо сервер WDTT із релізу Hydra і закріплений установщик апстріму та перевіримо обидва SHA-256",
            "سرور WDTT را از انتشار Hydra و نصب‌کننده ثابت upstream دانلود می‌کنیم و هر دو SHA-256 را بررسی می‌کنیم",
            "从 Hydra 发布下载 WDTT 服务器和固定的上游安装脚本，并校验两者的 SHA-256"),
        "Install the server with the official installer and invent a strong connection password" to arrayOf(
            "Встановимо сервер офіційним установщиком і вигадаємо надійний пароль підключення",
            "سرور را با نصب‌کننده رسمی نصب می‌کنیم و یک رمز اتصال قوی می‌سازیم",
            "用官方安装脚本安装服务器，并生成一个强连接密码"),
        "Add a ready WDTT connection to “Servers” — you only need to tap “Connect”; the admin panel address and token are shown on the server card" to arrayOf(
            "Додамо готове підключення WDTT у «Сервери» — залишиться натиснути «Підключити»; адресу адмін-панелі та токен показано на картці сервера",
            "یک اتصال آماده WDTT به «سرورها» اضافه می‌کنیم — فقط باید «اتصال» را بزنید؛ نشانی پنل مدیریت و توکن روی کارت سرور نمایش داده می‌شود",
            "将现成的 WDTT 连接添加到“服务器”——只需点击“连接”；管理面板地址和令牌显示在服务器卡片上"),
        "Your own WDTT star for the built-in qWDTT client: a ready connection appears in “Servers” right after installation." to arrayOf(
            "Власна зірка WDTT для вбудованого клієнта qWDTT: готове підключення з'являється в «Серверах» одразу після встановлення.",
            "ستاره WDTT خودتان برای کلاینت داخلی qWDTT: اتصال آماده بلافاصله پس از نصب در «سرورها» ظاهر می‌شود.",
            "为内置 qWDTT 客户端准备的自有 WDTT 星标：安装完成后“服务器”中即出现现成连接。"),
        // ------------------------------------------------------------------------------------------------ Сервер Slipstream (0.8.6)
        "Download the Slipstream server and the small proxy sources from GitHub and verify their SHA-256" to arrayOf(
            "Завантажимо сервер Slipstream і вихідний код маленького проксі з GitHub і перевіримо їхній SHA-256",
            "سرور Slipstream و کد منبع پروکسی کوچک را از GitHub دانلود می‌کنیم و SHA-256 آن‌ها را بررسی می‌کنیم",
            "从 GitHub 下载 Slipstream 服务器和小型代理的源码，并校验它们的 SHA-256"),
        "Build the proxy and issue the server its own certificate" to arrayOf(
            "Зберемо проксі та випустимо для сервера власний сертифікат",
            "پروکسی را می‌سازیم و برای سرور یک گواهی اختصاصی صادر می‌کنیم",
            "编译代理并为服务器签发自己的证书"),
        "Start the server: it receives connections over DNS for your domain" to arrayOf(
            "Запустимо сервер: він приймає з'єднання через DNS для вашого домену",
            "سرور را اجرا می‌کنیم: اتصال‌ها را از طریق DNS برای دامنه شما دریافت می‌کند",
            "启动服务器：它通过 DNS 为您的域名接收连接"),
        "Add a ready Slipstream connection to “Servers” — it works on a Linux computer" to arrayOf(
            "Додамо готове підключення Slipstream у «Сервери» — ним можна користуватися на комп'ютері з Linux",
            "یک اتصال آماده Slipstream به «سرورها» اضافه می‌کنیم — روی رایانه با Linux کار می‌کند",
            "将现成的 Slipstream 连接添加到“服务器”——可在 Linux 电脑上使用"),
        "Your own Slipstream server: the tunnel looks like ordinary DNS requests. Connect from a Linux computer — point the domain at the server first." to arrayOf(
            "Власний сервер Slipstream: тунель виглядає як звичайні запити DNS. Підключатися можна з комп'ютера з Linux — для цього домен потрібно заздалегідь направити на сервер.",
            "سرور Slipstream خودتان: تونل شبیه درخواست‌های عادی DNS به نظر می‌رسد. از رایانه با Linux متصل شوید — ابتدا دامنه را به سمت سرور ببرید.",
            "自己的 Slipstream 服务器：隧道看起来像普通的 DNS 请求。可从 Linux 电脑连接——需先将域名指向服务器。"),
        // ------------------------------------------------------------------------------------------------ AdGuard Home (0.8.7)
        "Download the pinned release from GitHub and verify the archive's SHA-256" to arrayOf(
            "Завантажимо закріплений випуск з GitHub і перевіримо SHA-256 архіву",
            "نسخه ثابت را از GitHub دانلود می‌کنیم و SHA-256 بایگانی را بررسی می‌کنیم",
            "从 GitHub 下载固定版本，并校验压缩包的 SHA-256"),
        "Free port 53 (turn off the system DNS stub, if any) and start the service" to arrayOf(
            "Звільнимо порт 53 (вимкнемо системну DNS-заглушку, якщо вона є) і запустимо службу",
            "پورت 53 را آزاد می‌کنیم (در صورت وجود، stub سیستم DNS را خاموش می‌کنیم) و سرویس را اجرا می‌کنیم",
            "释放 53 端口（如有系统 DNS 存根则关闭）并启动服务"),
        "Set up the DNS server without the wizard: no DHCP, website only through Hydra's tunnel; invent the admin login and password" to arrayOf(
            "Налаштуємо DNS-сервер без майстра: без DHCP, сайт — лише через тунель Hydra; придумаємо логін і пароль адміністратора",
            "سرور DNS را بدون جادوگر تنظیم می‌کنیم: بدون DHCP، وب‌سایت فقط از طریق تونل Hydra؛ نام کاربری و رمز مدیر را انتخاب می‌کنیم",
            "无需向导即可设置 DNS 服务器：不启用 DHCP，网站仅通过 Hydra 隧道访问；并生成管理员登录名和密码"),
        "Set the server address as DNS in your devices' settings — ads and trackers will be blocked" to arrayOf(
            "Вкажіть адресу сервера як DNS у налаштуваннях пристроїв — реклама і трекери блокуватимуться",
            "آدرس سرور را به‌عنوان DNS در تنظیمات دستگاه‌هایتان وارد کنید — تبلیغ‌ها و ردیاب‌ها مسدود می‌شوند",
            "在设备设置中将服务器地址填为 DNS——广告和跟踪器将被屏蔽"),
        "Your own DNS server that blocks ads and trackers for every device at home. Not a VPN: it runs as a separate service on the server." to arrayOf(
            "Власний DNS-сервер, який блокує рекламу і трекери для всіх пристроїв удома. Не VPN: працює як окрема служба на сервері.",
            "سرور DNS خودتان که تبلیغ‌ها و ردیاب‌ها را برای همه دستگاه‌های خانه مسدود می‌کند. VPN نیست: به‌صورت سرویس جداگانه روی سرور اجرا می‌شود.",
            "您自己的 DNS 服务器，为家中所有设备屏蔽广告和跟踪器。它不是 VPN：作为服务器上的独立服务运行。"),
        // ------------------------------------------------------------------------------------------------ Свой домен и сертификат AdGuard Home (0.8.7)
        "Check that the domain points to this server and that the encrypted DNS ports are free" to arrayOf(
            "Перевіримо, що домен вказує на цей сервер і що порти для шифрованого DNS вільні",
            "بررسی می‌کنیم که دامنه به این سرور اشاره می‌کند و پورت‌های DNS رمزگذاری‌شده آزاد هستند",
            "检查域名是否指向此服务器，以及加密 DNS 端口是否空闲"),
        "Download the pinned certificate tool release from GitHub and verify its SHA-256" to arrayOf(
            "Завантажимо закріплений випуск програми для сертифікатів з GitHub і перевіримо його SHA-256",
            "نسخهٔ ثابت ابزار گواهی را از GitHub دانلود می‌کنیم و SHA-256 آن را بررسی می‌کنیم",
            "从 GitHub 下载固定版本的证书工具，并校验其 SHA-256"),
        "Issue a real Let's Encrypt certificate: through Cloudflare by token (stored on the server as a root-only file) or over the HTTP check (port 80 must be reachable from the Internet)" to arrayOf(
            "Випустимо справжній сертифікат Let's Encrypt: через Cloudflare за токеном (зберігається на сервері файлом, доступним лише root) або шляхом перевірки через сайт (порт 80 має бути доступний з інтернету)",
            "گواهی واقعی Let's Encrypt صادر می‌کنیم: از طریق Cloudflare با توکن (به‌صورت فایلی فقط برای root روی سرور نگه‌داری می‌شود) یا با بررسی HTTP (پورت ۸۰ باید از اینترنت در دسترس باشد)",
            "签发真正的 Let's Encrypt 证书：通过 Cloudflare 令牌（以仅 root 可读的文件保存在服务器上），或通过 HTTP 验证（端口 80 必须可从互联网访问）"),
        "Enable in AdGuard Home only the services you selected: DoH, DoT or DNS-over-QUIC" to arrayOf(
            "Увімкнемо в AdGuard Home лише вибрані вами служби: DoH, DoT або DNS-over-QUIC",
            "در AdGuard Home فقط سرویس‌هایی را که انتخاب کردید فعال می‌کنیم: DoH، DoT یا DNS-over-QUIC",
            "在 AdGuard Home 中仅启用您选择的服务：DoH、DoT 或 DNS-over-QUIC"),
        "Set up automatic certificate renewal — daily, without your involvement" to arrayOf(
            "Налаштуємо автоматичне продовження сертифіката — щодня, без вашої участі",
            "تمدید خودکار گواهی را تنظیم می‌کنیم — روزانه، بدون دخالت شما",
            "设置证书自动续期——每天进行，无需您参与"),
        "Open the ports of the selected services in the server firewall" to arrayOf(
            "Відкриємо порти вибраних служб у файрволі сервера",
            "پورت‌های سرویس‌های انتخاب‌شده را در فایروال سرور باز می‌کنیم",
            "在服务器防火墙中打开所选服务的端口"),
        "A real certificate for DNS on your own domain: devices can reach your own AdGuard over an encrypted channel." to arrayOf(
            "Справжній сертифікат для DNS на власному домені: пристрої можуть звертатися до свого AdGuard по шифрованому каналу.",
            "گواهی واقعی برای DNS روی دامنهٔ خودتان: دستگاه‌ها می‌توانند از طریق کانال رمزگذاری‌شده به AdGuard خودتان دسترسی داشته باشند.",
            "为自有域名上的 DNS 提供真实证书：设备可通过加密通道访问您自己的 AdGuard。"),
        // ------------------------------------------------------------------------------------------------ Hiddify-Manager (0.8.6)
        "Check that the server runs Ubuntu 22 or newer — otherwise installation does not start" to arrayOf(
            "Перевіримо, що на сервері Ubuntu 22 або новіша — інакше встановлення не почнеться",
            "بررسی می‌کنیم که سرور Ubuntu 22 یا جدیدتر داشته باشد — در غیر این صورت نصب آغاز نمی‌شود",
            "检查服务器是否运行 Ubuntu 22 或更新版本——否则不会开始安装"),
        "Download the pinned official %s release and verify its SHA-256" to arrayOf(
            "Завантажимо офіційний випуск %s закріпленої версії та перевіримо його SHA-256",
            "انتشار رسمی %s با نسخهٔ ثابت را دانلود و SHA-256 آن را بررسی می‌کنیم",
            "下载固定版本的 %s 官方发布包并验证其 SHA-256"),
        "Install the panel (a few minutes) and turn off its auto-update so the version does not change by itself" to arrayOf(
            "Встановимо панель (кілька хвилин) і вимкнемо її автооновлення, щоб версія не змінювалася сама",
            "پنل را نصب می‌کنیم (چند دقیقه) و به‌روزرسانی خودکار آن را خاموش می‌کنیم تا نسخه خودبه‌خود تغییر نکند",
            "安装面板（需要几分钟）并关闭自动更新，使版本不会自行更改"),
        "The panel website address is shown on the server card; you create users and connections on the panel website" to arrayOf(
            "Адресу сайту панелі покажемо на картці сервера; користувачів і підключення заведете на сайті панелі",
            "نشانی وب‌سایت پنل روی کارت سرور نشان داده می‌شود؛ کاربران و اتصال‌ها را در وب‌سایت پنل می‌سازید",
            "面板网站地址显示在服务器卡片上；用户和连接在面板网站上创建"),
        "A panel with many protocols for phones and computers. Installs only on Ubuntu 22 or newer; managed on its own website." to arrayOf(
            "Панель з багатьма протоколами для телефона й комп'ютера. Встановлюється лише на Ubuntu 22 або новіше; керується на власному сайті.",
            "پنلی با پروتکل‌های فراوان برای گوشی و رایانه. فقط روی Ubuntu 22 یا جدیدتر نصب می‌شود؛ مدیریت در وب‌سایت خودش.",
            "支持手机和电脑多种协议的面板。仅可安装在 Ubuntu 22 或更新版本上；在其自身网站上管理。"),
    )

    /** Все ключи — для проверки полноты в тестах. */
    val keys: Set<String> get() = T.keys
}
