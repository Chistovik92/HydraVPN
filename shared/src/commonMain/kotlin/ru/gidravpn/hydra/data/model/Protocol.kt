package ru.gidravpn.hydra.data.model

import ru.gidravpn.hydra.i18n.tr

/**
 * Семейства протоколов, поддерживаемые клиентом.
 *
 * SSTP, L2TP и PPTP — userspace-реализации на Kotlin (PPP-стек vpn/ppp), не требуют нативных .aar.
 * PPTP (0.7.19) на Android работает только с root (GRE через raw-сокет), на ПК — Windows (RAS) — см. docs/PROTOCOLS.md.
 *
 * Ознакомительные/экспериментальные протоколы ([WDTT], [OLCRTC])
 * помечены [beta] = true и отображаются в UI с плашкой BETA.
 */
enum class Protocol(
    val id: String,
    val displayName: String,
    val engine: Engine,
    val beta: Boolean = false,
    val shortCode: String = id.take(3).uppercase(),
) {
    SSTP      ("sstp",   "SSTP (TLS/PPP)",           Engine.USERSPACE),
    L2TP      ("l2tp",   "L2TP (PPP/UDP)",           Engine.USERSPACE),
    PPTP      ("pptp",   "PPTP (GRE, root)",         Engine.USERSPACE),
    VLESS     ("vless",  "VLESS (Xray/sing-box)",    Engine.SINGBOX, shortCode = "VL"),
    VMESS     ("vmess",  "VMess",                    Engine.SINGBOX, shortCode = "VM"),
    TROJAN    ("trojan", "Trojan",                   Engine.SINGBOX, shortCode = "TR"),
    SHADOWSOCKS("ss",    "Shadowsocks",              Engine.SINGBOX, shortCode = "SS"),
    HYSTERIA2 ("hysteria2", "Hysteria2",             Engine.SINGBOX, shortCode = "HY2"),
    TUIC      ("tuic",   "TUIC v5",                  Engine.SINGBOX, shortCode = "TUIC"),
    // 0.8.6: протоколы из самого sing-box 1.14.7 (без новых движков)
    ANYTLS    ("anytls", "AnyTLS",                   Engine.SINGBOX, shortCode = "AT"),
    SSH       ("ssh",    "SSH",                      Engine.SINGBOX, shortCode = "SSH"),
    SNELL     ("snell",  "Snell",                    Engine.SINGBOX, shortCode = "SN"),
    // 0.8.6: только форк hiddify-sing-box (см. HiddifyLinks / HydraNodeLink)
    MIERU     ("mieru",  "Mieru",                    Engine.SINGBOX, shortCode = "MIE"),
    SHADOWTLS ("shadowtls", "ShadowTLS",             Engine.SINGBOX, shortCode = "STL"),
    NAIVE     ("naive",  "Naive",                    Engine.SINGBOX, shortCode = "NAI"),
    SOAR      ("soar",   "SOAR (DNS)",               Engine.SINGBOX, shortCode = "SOA"),
    SUDOKU    ("sudoku", "Sudoku",                   Engine.SINGBOX, shortCode = "SUD"),
    BOND      ("bond",   tr("sf80473099a"), Engine.SINGBOX, shortCode = "BND"),
    GOOSERELAY("gooserelay", "GooseRelay",           Engine.SINGBOX, shortCode = "GSR"),
    PSIPHON   ("psiphon","Psiphon",                  Engine.SINGBOX, shortCode = "PSI"),
    DNSTT     ("dnstt",  "DNSTT (DNS)",              Engine.SINGBOX, shortCode = "DNT"),
    MASTERDNS ("masterdns", "MasterDNS (DNS)",       Engine.SINGBOX, shortCode = "MDN"),
    MASQUE    ("masque", "WARP over MASQUE",         Engine.SINGBOX, shortCode = "MSQ"),
    WARP      ("warp",   "Cloudflare WARP",          Engine.SINGBOX, shortCode = "WARP"),
    CALL      ("call",   "Call tunnel",              Engine.SINGBOX, shortCode = "CALL"),
    TUNNEL    ("tunnel", tr("sefbdcc5b1b"),        Engine.SINGBOX, shortCode = "TUN"),
    WIREGUARD ("wireguard", "WireGuard",             Engine.SINGBOX, shortCode = "WG"),
    AMNEZIAWG ("awg",    "AmneziaWG",                Engine.AWG,     shortCode = "AWG"),
    WDTT      ("wdtt",   "WDTT (WG over TURN, VK)",   Engine.WDTT,  beta = true),
    OLCRTC    ("olcrtc", "olcRTC (TCP over WebRTC)", Engine.OLCRTC, beta = true),
    OPENFLUX  ("openflux", "OpenFlux (Yandex/MAX/Mail.ru)", Engine.OPENFLUX, beta = true, shortCode = "OFX"),
    BYEDPI    ("byedpi", tr("s75dba578fa"),       Engine.BYEDPI, shortCode = "DPI"),
    TRUSTTUNNEL("trusttunnel", "TrustTunnel",        Engine.TRUSTTUNNEL, shortCode = "TT"),
    // 0.8.6: Slipstream (EndPositive/slipstream) — скрытый канал поверх DNS на QUIC; клиент — только Linux (ПК)
    SLIPSTREAM("slipstream", "Slipstream (DNS/QUIC)", Engine.SLIPSTREAM, beta = true, shortCode = "SLP");

    companion object {
        fun fromId(id: String): Protocol? = entries.firstOrNull { it.id == id }
    }
}

/**
 * Нативный движок, который будет обслуживать соединение.
 *  - [SINGBOX] — sing-box (libbox.aar): proxy-протоколы + WireGuard;
 *  - [XRAY] — Xray-core (libXray.aar + tun2socks);
 *  - [AWG] — amneziawg-go.aar (обфусцированный WireGuard);
 *  - [USERSPACE] — чистый Kotlin (PPP-стек): SSTP, L2TP, PPTP;
 *  - [WDTT] — нативный libclient.so (WG через TURN, VK-auth) — beta;
 *  - [OLCRTC] — исполняемый libolcrtc.so, подпроцесс + SOCKS5 → sing-box (TCP over WebRTC) — beta;
 *  - [OPENFLUX] — исполняемый libopenflux.so, подпроцесс + SOCKS5 → sing-box — beta;
 *  - [BYEDPI] — исполняемый libciadpi.so (ByeDPI), подпроцесс + SOCKS5 → sing-box: обход DPI без сервера;
 *  - [TRUSTTUNNEL] — нативный trusttunnel_client (TrustTunnelClient, Apache-2.0), подпроцесс + SOCKS5 → sing-box;
 *  - [SLIPSTREAM] — исполняемый slipstream-client (Apache-2.0 с LGPL-3.0-компонентом SPCDNS; тексты лицензий —
 *    desktop/packaging/licenses/LICENSE-slipstream; только Linux x86_64/arm64), TCP-форвардер на петле →
 *    sing-box outbound socks — beta; на Android и iOS недоступен;
 *  - [UNAVAILABLE] — зарезервировано для протоколов, невозможных на платформе (сейчас не используется).
 */
enum class Engine { SINGBOX, XRAY, AWG, USERSPACE, WDTT, OLCRTC, OPENFLUX, BYEDPI, TRUSTTUNNEL, SLIPSTREAM, UNAVAILABLE }