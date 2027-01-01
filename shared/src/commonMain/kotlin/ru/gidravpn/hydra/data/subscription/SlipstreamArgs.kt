package ru.gidravpn.hydra.data.subscription

import ru.gidravpn.hydra.i18n.tr
import ru.gidravpn.hydra.i18n.t

import ru.gidravpn.hydra.data.model.ServerProfile

/**
 * Профиль Slipstream → аргументы клиента upstream (`slipstream-client`, [SlipstreamLink], 0.8.6) — только ПК на Linux:
 * у апстрима есть сборки linux-x86_64 и linux-arm64, на Android, iOS, Windows и macOS клиента нет.
 *
 * Клиент — прозрачный TCP-форвардер, а не SOCKS5: каждое соединение с его слушателем (`--tcp-listen-port`, всегда
 * 0.0.0.0) переносится на сервер и попадает там в SOCKS5-сервер (`127.0.0.1:<socksPort>`, его ставит «Мои серверы»);
 * протокол SOCKS5 с ним говорит sing-box. Поэтому на ПК перед клиентом стоит петлевой форвардер: sing-box ходит только
 * на `127.0.0.1`, а слушатель клиента на всех интерфейсах ни одно приложение Hydra не использует напрямую.
 *
 * Сертификат сервера клиент не проверивает, авторизации нет: туннелем пользуется любой, кто знает домен.
 */
object SlipstreamArgs {

    /** Имя исполняемого файла: на ПК — в resources. */
    const val BINARY_NAME = "slipstream-client"
    /** Порт DNS-слушателя сервера (в ссылку не попадает: резолвер — всегда `:53`). */
    const val DNS_PORT = 53

    /** `--resolver=…` для всех резолверов профиля, первый — первым. */
    fun resolverArgs(p: ServerProfile): List<String> =
        SlipstreamLink.resolvers(p).map { (h, port) -> "--resolver=${SlipstreamLink.resolverArg(h, port)}" }

    /**
     * Аргументы клиента. [tcpListenPort] — порт слушателя `0.0.0.0`, перед которым стоит петлевой форвардер;
     * [gso] — `--gso` (ускорение отправки; по умолчанию выключено, как у апстрима).
     */
    fun build(p: ServerProfile, tcpListenPort: Int, gso: Boolean = false): List<String> {
        require(tcpListenPort in 1..65535) { t("s39d702172e", "Порт слушателя Slipstream вне диапазона: {0}", tcpListenPort) }
        val domain = p.uuidOrPassword.trim().lowercase().removeSuffix(".")
        require(SlipstreamLink.validDomain(domain)) { tr("sd0374d55a9") }
        require(SlipstreamLink.validHost(p.address.trim().removeSurrounding("[", "]"))) { tr("s5678a26b53") }
        return buildList {
            add("--tcp-listen-port=$tcpListenPort")
            resolverArgs(p).forEach(::add)
            add("--domain=$domain")
            add("--congestion-control=${SlipstreamLink.congestion(p)}")
            add("--keep-alive-interval=${SlipstreamLink.keepAliveMs(p)}")
            if (gso) add("--gso")
        }
    }

    /**
     * Аргументы сервера `slipstream-server`: DNS-слушатель `0.0.0.0:[dnsPort]`, соединения переносятся на SOCKS5
     * `127.0.0.1:<socksPort>`, сертификат ([cert], [key]) — самоподписанный, клиент его не проверяет.
     */
    fun serverArgs(domain: String, socksPort: Int, cert: String, key: String, dnsPort: Int = DNS_PORT): List<String> {
        require(SlipstreamLink.validDomain(domain)) { t("s8623deee49", "Slipstream: неверный домен {0}", domain) }
        require(socksPort in 1..65535 && dnsPort in 1..65535) { tr("s1c6025fa01") }
        return listOf(
            "--dns-listen-port=$dnsPort",
            "--target-address=127.0.0.1:$socksPort",
            "--domain=$domain",
            "--cert=$cert",
            "--key=$key",
        )
    }
}
