import Foundation

/// Параметры `[endpoint]` TrustTunnelClient v1.3.0 (Apache-2.0).
/// Нативный клиент работает в режиме AutoSetup + SOCKS5; системный TUN остаётся у Hydra/sing-box.
public struct TrustTunnelConfig: Equatable, Sendable {
    public enum UpstreamProtocol: String, Equatable, Sendable {
        case http2, http3

        /// `nil`/пустое значение — upstream default HTTP/2. `auto` и неизвестные
        /// значения отклоняются: silent downgrade меняет выбранный пользователю транспорт.
        public static func parse(_ raw: String?) -> UpstreamProtocol? {
            guard let normalized = raw?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(),
                  !normalized.isEmpty else { return .http2 }
            switch normalized {
            case "http2", "h2": return .http2
            case "http3", "h3", "quic": return .http3
            default: return nil
            }
        }
    }

    public var hostname: String
    public var addresses: [String]
    public var username: String
    public var password: String
    public var upstreamProtocol: UpstreamProtocol
    public var tlsProfile: String
    public var skipVerification: Bool
    public var certificatePem: String?
    public var hasIpv6: Bool
    public var clientRandom: String
    public var clientRandomAuthKey: String
    public var antiDpi: Bool
    public var dnsUpstreams: [String]
    public var name: String?
    public var customSni: String?

    public init(hostname: String, addresses: [String], username: String, password: String,
                upstreamProtocol: UpstreamProtocol = .http2, tlsProfile: String = "chrome",
                skipVerification: Bool = false, certificatePem: String? = nil, hasIpv6: Bool = true,
                clientRandom: String = "", clientRandomAuthKey: String = "", antiDpi: Bool = false,
                dnsUpstreams: [String] = [], name: String? = nil, customSni: String? = nil) {
        self.hostname = hostname
        self.addresses = addresses
        self.username = username
        self.password = password
        self.upstreamProtocol = upstreamProtocol
        self.tlsProfile = tlsProfile
        self.skipVerification = skipVerification
        self.certificatePem = certificatePem
        self.hasIpv6 = hasIpv6
        self.clientRandom = clientRandom
        self.clientRandomAuthKey = clientRandomAuthKey
        self.antiDpi = antiDpi
        self.dnsUpstreams = dnsUpstreams
        self.name = name
        self.customSni = customSni
    }

    /// Строгое преобразование профиля. Невалидные адреса, credentials и upstream
    /// отклоняются, а `extra.addresses` сохраняет порядок всех endpoint addresses.
    public static func from(profile: ServerProfile) -> TrustTunnelConfig? {
        let extra = profile.extraObject
        let credentials = profile.uuidOrPassword
        let credentialSeparator = credentials.firstIndex(of: ":")
        let credentialUser = credentialSeparator.map { String(credentials[..<$0]) } ?? ""
        let credentialPassword = credentialSeparator.map { String(credentials[credentials.index(after: $0)...]) } ?? credentials
        let username = firstNonBlank(string(extra, "username"), string(extra, "user"), credentialUser)
        let password = firstNonBlank(string(extra, "password"), credentialPassword)
        guard TrustTunnelValidation.credentials(username: username, password: password) else { return nil }

        let storedUpstream = string(extra, "upstream_protocol")
        let transport = profile.transport
        let rawUpstream = firstNonBlank(
            storedUpstream, transport.isEmpty || transport == "tcp" ? nil : transport)
        guard let upstream = UpstreamProtocol.parse(rawUpstream) else { return nil }

        let fallback = "\(hostForAddress(profile.address)):\(profile.port)"
        var rawAddresses: [String] = []
        if let stored = extra["addresses"] {
            guard let values = stored as? [Any], !values.isEmpty else { return nil }
            for value in values {
                guard let address = value as? String else { return nil }
                rawAddresses.append(address)
            }
        } else {
            rawAddresses = [fallback]
        }
        var addresses: [String] = []
        for raw in rawAddresses {
            guard TrustTunnelValidation.address(raw) != nil else { return nil }
            addresses.append(raw)
        }
        guard !addresses.isEmpty else { return nil }

        let insecure = bool(extra, "insecure") || bool(extra, "skip_verification") || profile.security == "insecure"
        let sni = firstNonBlank(profile.sni, string(extra, "sni"))
        let hostname = firstNonBlank(string(extra, "hostname"), sni, profile.address)
        let clientRandom = string(extra, "client_random") ?? ""
        let authKey = string(extra, "client_random_auth_key") ?? ""
        guard TrustTunnelValidation.hostname(hostname), TrustTunnelValidation.clientRandom(clientRandom),
              TrustTunnelValidation.authKey(authKey) else { return nil }

        return TrustTunnelConfig(
            hostname: hostname, addresses: addresses, username: username, password: password,
            upstreamProtocol: upstream,
            tlsProfile: firstNonBlank(string(extra, "tls_profile"), profile.fingerprint, "chrome"),
            skipVerification: insecure,
            certificatePem: string(extra, "certificate").flatMap { $0.isEmpty ? nil : $0 },
            hasIpv6: bool(extra, "has_ipv6", default: true),
            clientRandom: clientRandom, clientRandomAuthKey: authKey,
            antiDpi: bool(extra, "anti_dpi"),
            dnsUpstreams: (extra["dns_upstreams"] as? [Any])?.compactMap { $0 as? String } ?? [],
            name: profile.name.isEmpty ? nil : profile.name,
            customSni: sni.isEmpty ? nil : sni)
    }

    var isValid: Bool {
        guard TrustTunnelValidation.hostname(hostname), !addresses.isEmpty,
              TrustTunnelValidation.credentials(username: username, password: password),
              TrustTunnelValidation.clientRandom(clientRandom),
              TrustTunnelValidation.authKey(clientRandomAuthKey) else { return false }
        return addresses.allSatisfy { TrustTunnelValidation.address($0) != nil }
    }

    /// `hostname` в upstream может иметь вид `sni|remote_id`.
    public var effectiveHostname: String {
        guard let separator = hostname.firstIndex(of: "|") else { return hostname }
        let remote = String(hostname[hostname.index(after: separator)...])
        return remote.isEmpty ? hostname : remote
    }

    public var effectiveSni: String {
        if let separator = hostname.firstIndex(of: "|") {
            let sni = String(hostname[..<separator])
            return sni.isEmpty ? effectiveHostname : sni
        }
        if let customSni, !customSni.isEmpty { return customSni }
        return effectiveHostname
    }

    private static func string(_ object: [String: Any], _ key: String) -> String? {
        if let value = object[key] as? String { return value }
        if let value = object[key] as? NSNumber { return value.stringValue }
        return nil
    }

    private static func bool(_ object: [String: Any], _ key: String, default defaultValue: Bool = false) -> Bool {
        if let value = object[key] as? Bool { return value }
        if let value = object[key] as? NSNumber { return value.boolValue }
        if let value = object[key] as? String {
            switch value.lowercased() {
            case "1", "true", "yes", "on": return true
            case "0", "false", "no", "off": return false
            default: break
            }
        }
        return defaultValue
    }

    private static func firstNonBlank(_ values: String?...) -> String {
        values.compactMap { $0 }.first { !$0.isEmpty } ?? ""
    }

    private static func hostForAddress(_ address: String) -> String {
        address.contains(":") && !address.hasPrefix("[") && address.filter { $0 == ":" }.count > 1
            ? "[\(address)]" : address
    }
}
