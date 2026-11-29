import Foundation

/// Импорт TrustTunnel: официальный binary `tt://?<base64url>`, `[endpoint]` TOML
/// и человекочитаемый URI Hydra. Binary-декодер полностью локальный и не использует FFI.
public enum TrustTunnelLink {
    public static func isTrustTunnelLink(_ link: String) -> Bool {
        let scheme = link.components(separatedBy: "://").first?.lowercased() ?? ""
        return scheme == "tt" || scheme == "trusttunnel"
    }

    public static func isOfficialBinaryDeeplink(_ link: String) -> Bool {
        guard isTrustTunnelLink(link), let range = link.range(of: "://") else { return false }
        let body = String(link[range.upperBound...]).trimmingCharacters(in: .whitespacesAndNewlines)
        let query = body.hasPrefix("?") ? String(body.dropFirst()) : body
        guard !query.isEmpty, !body.contains("@"), !query.contains("="), query.count % 4 != 1 else {
            return false
        }
        return query.allSatisfy { $0.isASCII && ($0.isLetter || $0.isNumber || $0 == "-" || $0 == "_") }
    }

    public static func parse(_ link: String) -> ServerProfile? {
        guard isTrustTunnelLink(link), let range = link.range(of: "://") else { return nil }
        let body = String(link[range.upperBound...]).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !body.isEmpty else { return nil }
        if body.hasPrefix("?") || isOfficialBinaryDeeplink(link) {
            return fromOfficialBinary(body)
        }
        if body.contains("[endpoint]") || body.hasPrefix("hostname") || body.hasPrefix("[endpoint") {
            return fromEndpointToml(body)
        }
        return fromUri(body)
    }

    private struct Parameters {
        var name: String
        var hostname: String
        var addresses: [String]
        var username: String
        var password: String
        var upstream: String?
        var tlsProfile = "chrome"
        var skipVerification = false
        var hasIpv6 = true
        var antiDpi = false
        var customSni: String?
        var clientRandom: String?
        var clientRandomAuthKey: String?
        var certificate: String?
        var dnsUpstreams: [String] = []
    }

    private static func fromOfficialBinary(_ body: String) -> ServerProfile? {
        guard let value = TrustTunnelDeeplink.decode(body),
              let hostname = value.hostname, !value.addresses.isEmpty,
              let username = value.username, let password = value.password else {
            // subscription-only v2 требует сетевой загрузки; Hydra импортирует только
            // самодостаточный static config и не делает скрытый network fallback.
            return nil
        }
        return makeProfile(Parameters(
            name: firstNonBlank(value.name, "TrustTunnel \(hostname)"), hostname: hostname,
            addresses: value.addresses, username: username, password: password,
            upstream: value.upstreamProtocol, tlsProfile: value.tlsProfile,
            skipVerification: value.skipVerification, hasIpv6: value.hasIpv6, antiDpi: value.antiDpi,
            customSni: value.customSni, clientRandom: value.clientRandom,
            clientRandomAuthKey: value.clientRandomAuthKey, certificate: value.certificate,
            dnsUpstreams: value.dnsUpstreams))
    }

    private static func fromEndpointToml(_ body: String) -> ServerProfile? {
        let normalized = body.replacingOccurrences(of: "\r\n", with: "\n")
        var section = normalized
        if let marker = normalized.range(of: "[endpoint]") {
            section = String(normalized[marker.upperBound...])
        } else if section.hasPrefix("[endpoint"), let close = section.firstIndex(of: "]") {
            section = String(section[section.index(after: close)...])
        }
        if let next = section.range(of: "\n[") { section = String(section[..<next.lowerBound]) }
        guard let table = parseTomlValues(section) else { return nil }
        let values = table.strings
        guard let hostname = values["hostname"], !hostname.isEmpty else { return nil }
        return makeProfile(Parameters(
            name: firstNonBlank(values["name"], "TrustTunnel \(hostname)"), hostname: hostname,
            addresses: table.arrays["addresses"] ?? [],
            username: values["username"] ?? "", password: values["password"] ?? "",
            upstream: values["upstream_protocol"],
            tlsProfile: firstNonBlank(values["tls_profile"], "chrome"),
            skipVerification: values["skip_verification"] == "true",
            hasIpv6: values["has_ipv6"] != "false", antiDpi: values["anti_dpi"] == "true",
            customSni: values["custom_sni"], clientRandom: values["client_random"],
            clientRandomAuthKey: values["client_random_auth_key"], certificate: values["certificate"],
            dnsUpstreams: table.arrays["dns_upstreams"] ?? []))
    }

    private static func fromUri(_ body: String) -> ServerProfile? {
        // @ в query/fragment не является разделителем user-info; сначала отделяем authority.
        let (authority, queryRaw, fragmentRaw) = splitHostQueryFragment(body)
        guard let at = authority.lastIndex(of: "@") else { return nil }
        let userInfoRaw = String(authority[..<at])
        let hostPort = String(authority[authority.index(after: at)...])
        guard let endpoint = TrustTunnelValidation.address(hostPort),
              let credentialSeparator = userInfoRaw.firstIndex(of: ":"),
              let username = urlDecode(String(userInfoRaw[..<credentialSeparator]), plusAsSpace: false),
              let password = urlDecode(String(userInfoRaw[userInfoRaw.index(after: credentialSeparator)...]), plusAsSpace: false),
              let query = parseQuery(queryRaw), let decodedFragment = urlDecode(fragmentRaw, plusAsSpace: false) else { return nil }

        let sniValue = firstNonBlank(query["sni"], query["hostname"], query["custom_sni"])
        let hostname = firstNonBlank(query["hostname"], sniValue, endpoint.host)
        let insecure = truthy(query["insecure"]) || truthy(query["skip_verification"]) || truthy(query["allow_insecure"])
        let name = firstNonBlank(decodedFragment, query["name"], "TrustTunnel \(endpoint.host)")
        return makeProfile(Parameters(
            name: name, hostname: hostname, addresses: [hostPort],
            username: username, password: password,
            upstream: firstNonBlank(query["upstream"], query["upstream_protocol"], "http2"),
            tlsProfile: firstNonBlank(query["tls_profile"], "chrome"), skipVerification: insecure,
            hasIpv6: !(query["has_ipv6"] == "0" || query["has_ipv6"] == "false"),
            antiDpi: truthy(query["anti_dpi"]), customSni: query["custom_sni"],
            clientRandom: query["client_random"], clientRandomAuthKey: query["client_random_auth_key"],
            certificate: query["certificate"], dnsUpstreams: []))
    }

    private static func makeProfile(_ value: Parameters) -> ServerProfile? {
        let rawAddresses = value.addresses.filter { !$0.isEmpty }
        let dnsUpstreams = value.dnsUpstreams.filter { !$0.isEmpty }
        guard TrustTunnelValidation.hostname(value.hostname),
              TrustTunnelValidation.credentials(username: value.username, password: value.password),
              let upstream = TrustTunnelConfig.UpstreamProtocol.parse(value.upstream),
              !rawAddresses.isEmpty else { return nil }
        if let random = value.clientRandom, !TrustTunnelValidation.clientRandom(random) { return nil }
        if let key = value.clientRandomAuthKey, !TrustTunnelValidation.authKey(key) { return nil }
        if let customSni = value.customSni, !customSni.isEmpty, !TrustTunnelValidation.hostname(customSni) {
            return nil
        }

        var addresses: [TrustTunnelValidation.Address] = []
        for raw in rawAddresses {
            guard let address = TrustTunnelValidation.address(raw) else { return nil }
            addresses.append(address)
        }
        guard let primary = addresses.first else { return nil }
        let storedAddresses = rawAddresses
        var extra: [String: Any] = [
            "username": value.username,
            "password": value.password,
            "hostname": value.hostname,
            "addresses": storedAddresses,
            "upstream_protocol": upstream.rawValue,
            "tls_profile": value.tlsProfile.isEmpty ? "chrome" : value.tlsProfile,
            "skip_verification": value.skipVerification,
            "has_ipv6": value.hasIpv6,
            "anti_dpi": value.antiDpi,
        ]
        if let customSni = value.customSni { extra["custom_sni"] = customSni }
        if let random = value.clientRandom, !random.isEmpty { extra["client_random"] = random }
        if let key = value.clientRandomAuthKey, !key.isEmpty { extra["client_random_auth_key"] = key }
        if let certificate = value.certificate, !certificate.isEmpty { extra["certificate"] = certificate }
        if !dnsUpstreams.isEmpty { extra["dns_upstreams"] = dnsUpstreams }

        return ServerProfile(
            name: value.name, protocolId: ServerProtocol.trusttunnel.rawValue,
            address: primary.host, port: primary.port,
            uuidOrPassword: "\(value.username):\(value.password)",
            sni: sni(hostname: value.hostname, customSni: value.customSni),
            transport: upstream.rawValue, security: value.skipVerification ? "insecure" : "tls",
            extra: LinkParser.json(extra))
    }

    private static func sni(hostname: String, customSni: String?) -> String {
        if let customSni, !customSni.isEmpty { return customSni }
        if hostname.contains("|") {
            return String(hostname.components(separatedBy: "|").first ?? hostname)
        }
        return hostname
    }

    private static func splitHostQueryFragment(_ input: String) -> (String, String, String) {
        var rest = input
        var fragment = ""
        if let hash = rest.firstIndex(of: "#") {
            fragment = String(rest[rest.index(after: hash)...])
            rest = String(rest[..<hash])
        }
        var query = ""
        if let question = rest.firstIndex(of: "?") {
            query = String(rest[rest.index(after: question)...])
            rest = String(rest[..<question])
        }
        return (rest, query, fragment)
    }

    private static func parseQuery(_ raw: String) -> [String: String]? {
        var result: [String: String] = [:]
        for part in raw.split(separator: "&") {
            let pair = part.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
            guard let key = urlDecode(String(pair[0])),
                  let value = urlDecode(pair.count > 1 ? String(pair[1]) : "") else { return nil }
            result[key] = value
        }
        return result
    }

    private struct TomlValues {
        var strings: [String: String] = [:]
        var arrays: [String: [String]] = [:]
    }

    private static let tomlStringKeys: Set<String> = [
        "hostname", "username", "password", "name", "custom_sni", "upstream_protocol",
        "tls_profile", "client_random", "client_random_auth_key", "certificate",
    ]
    private static let tomlBooleanKeys: Set<String> = ["skip_verification", "has_ipv6", "anti_dpi"]

    /// Минимальный однопроходный lexer для single-line TOML values секции [endpoint].
    /// Не поддерживает multiline strings: импортируемый inline PEM использует `\n` escapes.
    private static func parseTomlValues(_ section: String) -> TomlValues? {
        var result = TomlValues()
        for raw in section.components(separatedBy: "\n") {
            guard let withoutComment = stripTomlComment(raw) else { return nil }
            let line = withoutComment.trimmingCharacters(in: .whitespaces)
            if line.isEmpty || line.hasPrefix("[") { continue }
            guard let equals = line.firstIndex(of: "="),
                  let key = parseTomlKey(String(line[..<equals])) else { return nil }
            let rawValue = String(line[line.index(after: equals)...]).trimmingCharacters(in: .whitespaces)
            if key == "addresses" || key == "dns_upstreams" {
                guard result.arrays[key] == nil, result.strings[key] == nil,
                      let array = parseTomlStringArray(rawValue) else { return nil }
                result.arrays[key] = array
            } else {
                if tomlBooleanKeys.contains(key) {
                    guard rawValue == "true" || rawValue == "false" else { return nil }
                }
                if tomlStringKeys.contains(key) {
                    guard rawValue.hasPrefix("\"") || rawValue.hasPrefix("'") else { return nil }
                }
                guard result.strings[key] == nil, result.arrays[key] == nil,
                      let value = parseTomlScalar(rawValue) else { return nil }
                result.strings[key] = value
            }
        }
        return result
    }

    /// `#` начинает комментарий только вне basic/literal string; escaped quote не закрывает basic string.
    private static func stripTomlComment(_ raw: String) -> String? {
        let chars = Array(raw)
        var quote: Character?
        var escaped = false
        for (index, char) in chars.enumerated() {
            if quote == "\"" {
                if escaped {
                    escaped = false
                } else if char == "\\" {
                    escaped = true
                } else if char == "\"" {
                    quote = nil
                }
            } else if quote == "'" {
                if char == "'" { quote = nil }
            } else if char == "\"" || char == "'" {
                quote = char
            } else if char == "#" {
                return String(chars.prefix(index))
            }
        }
        return quote == nil ? raw : nil
    }

    private static func parseTomlKey(_ raw: String) -> String? {
        let key = raw.trimmingCharacters(in: .whitespaces)
        guard !key.isEmpty else { return nil }
        if key.hasPrefix("\"") || key.hasPrefix("'") { return parseTomlScalar(key) }
        guard key.allSatisfy({ $0.isASCII && ($0.isLetter || $0.isNumber || $0 == "_" || $0 == "-") }) else {
            return nil
        }
        return key
    }

    private static func parseTomlScalar(_ raw: String) -> String? {
        let value = raw.trimmingCharacters(in: .whitespaces)
        guard !value.isEmpty else { return nil }
        if value.hasPrefix("\"") || value.hasPrefix("'") { return parseTomlQuoted(value) }
        // Bare values сохраняются для boolean/number; malformed quote/array не маскируется под строку.
        guard !value.contains("\""), !value.contains("'"), !value.contains("["), !value.contains("]") else {
            return nil
        }
        return value
    }

    /// Декодирует basic TOML escapes ровно один раз; literal string возвращается без escape-обработки.
    private static func parseTomlQuoted(_ raw: String) -> String? {
        let chars = Array(raw)
        guard chars.count >= 2, chars[0] == "\"" || chars[0] == "'" else { return nil }
        let quote = chars[0]
        var result = ""
        var index = 1
        while index < chars.count {
            let char = chars[index]
            if char == quote { return index == chars.count - 1 ? result : nil }
            guard !isForbiddenTomlControl(char) else { return nil }
            if quote == "'" || char != "\\" {
                result.append(char)
                index += 1
                continue
            }

            index += 1
            guard index < chars.count else { return nil }
            let escape = chars[index]
            if escape == "u" || escape == "U" {
                let count = escape == "u" ? 4 : 8
                let start = index + 1
                let end = start + count
                guard end <= chars.count else { return nil }
                let digits = String(chars[start..<end])
                guard digits.allSatisfy({ $0.isASCII && $0.isHexDigit }),
                      let scalarValue = UInt32(digits, radix: 16),
                      let scalar = UnicodeScalar(scalarValue) else { return nil }
                result.append(contentsOf: String(scalar))
                index = end
                continue
            }
            let decoded: Character
            switch escape {
            case "\"": decoded = "\""
            case "\\": decoded = "\\"
            case "b": decoded = "\u{08}"
            case "t": decoded = "\t"
            case "n": decoded = "\n"
            case "f": decoded = "\u{0C}"
            case "r": decoded = "\r"
            default: return nil
            }
            result.append(decoded)
            index += 1
        }
        return nil
    }

    private static func parseTomlStringArray(_ raw: String) -> [String]? {
        let chars = Array(raw.trimmingCharacters(in: .whitespaces))
        guard !chars.isEmpty, chars[0] == "[" else { return nil }
        var result: [String] = []
        var index = 1
        while true {
            skipTomlWhitespace(chars, index: &index)
            guard index < chars.count else { return nil }
            if chars[index] == "]" {
                index += 1
                skipTomlWhitespace(chars, index: &index)
                return index == chars.count ? result : nil
            }
            guard chars[index] == "\"" || chars[index] == "'" else { return nil }

            let start = index
            let quote = chars[index]
            index += 1
            var closed = false
            while index < chars.count {
                if quote == "\"", chars[index] == "\\" {
                    guard index + 1 < chars.count else { return nil }
                    index += 2
                    continue
                }
                if chars[index] == quote {
                    index += 1
                    closed = true
                    break
                }
                index += 1
            }
            guard closed, let value = parseTomlQuoted(String(chars[start..<index])) else { return nil }
            result.append(value)

            skipTomlWhitespace(chars, index: &index)
            guard index < chars.count else { return nil }
            if chars[index] == "]" { continue }
            guard chars[index] == "," else { return nil }
            index += 1
        }
    }

    private static func skipTomlWhitespace(_ chars: [Character], index: inout Int) {
        while index < chars.count, chars[index] == " " || chars[index] == "\t" { index += 1 }
    }

    private static func isForbiddenTomlControl(_ char: Character) -> Bool {
        char.unicodeScalars.contains {
            $0.value <= 0x08 || (0x0A...0x1F).contains($0.value) || $0.value == 0x7F
        }
    }

    private static func urlDecode(_ value: String, plusAsSpace: Bool = true) -> String? {
        var index = value.startIndex
        while let percent = value[index...].firstIndex(of: "%") {
            let first = value.index(percent, offsetBy: 1, limitedBy: value.endIndex)
            let second = value.index(percent, offsetBy: 2, limitedBy: value.endIndex)
            guard let first, let second, first != value.endIndex, second != value.endIndex,
                  value[first].isASCII, value[first].isHexDigit,
                  value[second].isASCII, value[second].isHexDigit else { return nil }
            index = value.index(after: second)
        }
        let encoded = plusAsSpace ? value.replacingOccurrences(of: "+", with: " ") : value
        return encoded.removingPercentEncoding
    }

    private static func truthy(_ value: String?) -> Bool {
        ["1", "true", "yes", "on"].contains(value?.lowercased() ?? "")
    }

    private static func firstNonBlank(_ values: String?...) -> String {
        values.compactMap { $0 }.first { !$0.isEmpty } ?? ""
    }
}
