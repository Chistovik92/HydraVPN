package ru.gidravpn.hydra.proservers

/**
 * Закреплённые установщики панелей (0.8.2-rc3): тег и SHA-256 каждого скрипта, который Hydra скачивает на сервер и
 * запускает от root. Раньше ставился «последний выпуск» без проверки содержимого — перезалитый тег или подмена на пути
 * выполнили бы чужой код на сервере пользователя. Теперь ставится проверенный выпуск (пары «тег + хеш» обновляются в Hydra после
 * живого прогона панели на стенде), а скрипт с другим хешем не запускается.
 *
 * Не закрепляются (скачиваются «как есть», у апстрима нет версий): `get.docker.com` и `get.acme.sh`.
 *
 * Хеш — SHA-256 **сырого файла** с `raw.githubusercontent.com` (0.8.4-rc1: пин NX по ошибке был git-blob SHA-1
 * из поля `sha` GitHub API — такие пины никогда не совпадают; страж длины в `ScriptPinsTest`).
 */
object ScriptPins {
    const val XUI3_TAG = "v3.12.0"
    const val SUI_TAG = "v1.6.10"
    const val XUI_TAG = "v1.16.0"
    const val NEXORA_TAG = "v0.3.0"
    /** Репозиторий NX Panel (с 0.1.x репо переехало с `Nexora-VPN/panel`). */
    const val NEXORA_REPO = "nx-panel/panel"

    /** Ключ — `репозиторий@тег/файл`. */
    private val SHA256 = mapOf(
        "MHSanaei/3x-ui@v3.12.0/install.sh" to "74e7a67841e0390ca98bbcb91c1a931c2824eea0c8c4314214cdf8fafb787ec1",
        "alireza0/s-ui@v1.6.10/install.sh" to "dd006096233be273514f476fcc804b17c158d9133de5192f86a61c80415abcdb",
        "alireza0/x-ui@v1.16.0/install.sh" to "309c5d2c5ea9be3851e389933fb1eff53bf08cc6baab5cf4b280fc87726f3568",
        "nx-panel/panel@v0.3.0/install.sh" to "d83493dc3dc37c57b85528bafbcc7ef0281cb53c4e40e57d0d4b9c80965501c2",
        "PasarGuard/scripts@v0.1.11/pasarguard.sh" to "8125699258ba272b1fce5915c0f18f593fe1734a9961f2fad3579af3a8969743",
        "PasarGuard/scripts@v0.1.11/pg-node.sh" to "abedef14e3d7988ebc126ce58b179c1ab4311fca34da21687eb7e4d1cb2ee1c0",
        "remnawave/backend@3.4.11/docker-compose-prod.yml" to "4f9ca29cbb19c389a1cd6c10e378259dd2ec6bab8e7e06b78851207c2395b8a5",
        "remnawave/backend@3.4.11/.env.sample" to "45be9ce2071db59a50321994607bcb22280425572d0b6c7fb68f8878cbcbb2b7",
        // Hiddify-Manager (0.8.6): архив выпуска с github.com/…/releases/download — хеш из поля digest ассета, тоже SHA-256 файла.
        "hiddify/Hiddify-Manager@v14.2.0/hiddify-manager.zip" to "31dccba1a6e086d470d1292a85507cdc531672d37b18ac6c756048216a0714fc",
        // Сервер WDTT (0.8.6-b): сырой deploy.sh апстрима с закреплённого коммита (SpaceNeuroX/proxy-turn-vk-android, [WdttServerPanel.UPSTREAM_REF]).
        "SpaceNeuroX/proxy-turn-vk-android@3c5ccb6ae0e80c04a81c5177e4e2d8eb0d4cc649/app/src/main/assets/deploy.sh" to "7543a6f6b5eed820aa2ace16ecd39d18bf65298f36af24446a6f5ace6fbb176e",
        // Slipstream (0.8.6): бинарники апстрима v0.1.1 с github.com/…/releases/download и архив исходников microsocks
        // ([SlipstreamServerPanel]); хеши — SHA-256 самих файлов.
        "EndPositive/slipstream@v0.1.1/slipstream-server-v0.1.1-linux-x86_64" to "505f1809bc9feb682d2eb5716232c5aed0fcd34344ea1194b684629f1b7cbab8",
        "EndPositive/slipstream@v0.1.1/slipstream-server-v0.1.1-linux-arm64" to "03a7e2b1fba5428f3bfee4b7a0c6ef58b044ea89b221cc8d13d72482a2bb586e",
        "rofl0r/microsocks@98421a21c4adc4c77c0cf3a5d650cc28ad3e0107/microsocks-98421a21c4adc4c77c0cf3a5d650cc28ad3e0107.tar.gz" to "ce66b1977fecfe6fb11d4b1faffc185a2fc4b98c36093fe15b72042338f59a65",
        // AdGuard Home (0.8.7): архивы выпуска v1.0.3 с github.com/…/releases/download ([AdGuardPanel]); хеши — из checksums.txt
        // выпуска, совпадают с полем digest ассетов GitHub.
        "AdguardTeam/AdGuardHome@v1.0.3/AdGuardHome_linux_amd64.tar.gz" to "a0c599480f511178abec1fe1c05a7a7656a9772611618f1968243bd62ccabd2e",
        "AdguardTeam/AdGuardHome@v1.0.3/AdGuardHome_linux_arm64.tar.gz" to "87ccc0d235f4d6b1746ca173d4df9e6badda0a03ff91c499c4bf6d2df78cee45",
        // Сертификат для AdGuard Home (0.8.7, [AdGuardTls]): ACME-клиент lego v5.10.3 (в самой AdGuard Home v1.0.3 клиента нет) — архивы
        // с github.com/…/releases/download; хеши — из lego_5.10.3_checksums.txt, совпадают с полем digest ассетов (amd64 сверен
        // при загрузке на стенде 29.12.2026).
        "go-acme/lego@v5.10.3/lego_v5.10.3_linux_amd64.tar.gz" to "7cc659e72831edb002a772269b8c23eddb258f620ab2b3406bda52ea3223aa24",
        "go-acme/lego@v5.10.3/lego_v5.10.3_linux_arm64.tar.gz" to "0332bfe7917da3799c1d0e0cba9e4720bdcb757cd7bd2d25495580079be42999",
    )

    fun sha256(repo: String, ref: String, file: String): String? = SHA256["$repo@$ref/$file"]

    /** Все закреплённые хеши — страж длины/алфавита в ScriptPinsTest (ловит git-blob SHA-1 из GitHub API). */
    val pinnedHashes: Collection<String> get() = SHA256.values

    /**
     * Фрагмент shell: сверить скачанный [path] с закреплённым хешем; не совпал — файл удаляется, шаг завершается ошибкой.
     * Для пары, которой нет в таблице (тег не из закреплённых), — пустая строка (проверки нет; так ставят только тесты).
     */
    fun verify(repo: String, ref: String, file: String, path: String): String {
        val sha = sha256(repo, ref, file) ?: return ""
        return "(echo '$sha  $path' | sha256sum -c - >/dev/null 2>&1 || { echo 'ОШИБКА: SHA-256 $file ($repo $ref) не совпал с проверенным в Hydra — скрипт не запущен'; rm -f $path; false; })"
    }
}
