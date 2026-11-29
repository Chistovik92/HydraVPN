import Foundation

/// Синтаксические проверки TrustTunnel без DNS и других сетевых вызовов.
/// Формат адресов соответствует upstream `resolve_endpoint_address`: порт обязателен,
/// IPv6 записывается в квадратных скобках, нулевой порт не допускается.
enum TrustTunnelValidation {
    struct Address: Equatable {
        let host: String
        let port: Int
    }

    static func address(_ raw: String) -> Address? {
        let value = raw
        guard !value.isEmpty, value == value.trimmingCharacters(in: .whitespacesAndNewlines) else { return nil }

        let host: String
        let portText: String
        if value.hasPrefix("[") {
            guard let close = value.firstIndex(of: "]") else { return nil }
            host = String(value[value.index(after: value.startIndex)..<close])
            let rest = String(value[value.index(after: close)...])
            guard rest.hasPrefix(":"), !rest.dropFirst().isEmpty,
                  !host.contains("]"), isIPv6(host) else { return nil }
            portText = String(rest.dropFirst())
        } else {
            guard value.filter({ $0 == ":" }).count == 1,
                  let colon = value.lastIndex(of: ":") else { return nil }
            host = String(value[..<colon])
            portText = String(value[value.index(after: colon)...])
            guard isHost(host) else { return nil }
        }

        guard isDecimalPort(portText), let port = Int(portText), (1...65535).contains(port) else {
            return nil
        }
        return Address(host: host, port: port)
    }

    static func credentials(username: String, password: String) -> Bool {
        !username.isEmpty && !password.isEmpty && !username.contains("\0") && !password.contains("\0")
    }

    static func hostname(_ value: String) -> Bool {
        guard !value.isEmpty, !value.contains("\0") else { return false }
        return value.unicodeScalars.allSatisfy { $0.value > 0x20 && $0.value != 0x7F }
    }

    static func clientRandom(_ value: String) -> Bool {
        let parts = value.split(separator: "/", maxSplits: 1, omittingEmptySubsequences: false)
        return parts.count <= 2 && parts.allSatisfy { isHex(String($0), allowEmpty: true) }
    }

    static func authKey(_ value: String) -> Bool {
        isHex(value, allowEmpty: true)
    }

    static func isHex(_ value: String, allowEmpty: Bool = false) -> Bool {
        if value.isEmpty { return allowEmpty }
        guard value.count % 2 == 0 else { return false }
        return value.allSatisfy { $0.isASCII && $0.isHexDigit }
    }

    private static func isDecimalPort(_ value: String) -> Bool {
        !value.isEmpty && value.allSatisfy { $0.isASCII && $0.isNumber }
    }

    private static func isHost(_ host: String) -> Bool {
        guard !host.isEmpty, !host.contains(":"), host.utf8.count <= 253 else { return false }
        if host.allSatisfy({ $0.isNumber || $0 == "." }) {
            return ipv4Groups(host) != nil
        }
        return isDNSName(host)
    }

    private static func isDNSName(_ host: String) -> Bool {
        guard host.allSatisfy({ $0.isASCII }) else { return false }
        let value = host.hasSuffix(".") ? String(host.dropLast()) : host
        guard !value.isEmpty else { return false }
        return value.split(separator: ".", omittingEmptySubsequences: false).allSatisfy { label in
            guard !label.isEmpty, label.count <= 63,
                  let first = label.first, let last = label.last,
                  first.isLetter || first.isNumber, last.isLetter || last.isNumber else { return false }
            return label.allSatisfy { $0.isLetter || $0.isNumber || $0 == "-" }
        }
    }

    private static func isIPv6(_ host: String) -> Bool {
        guard !host.isEmpty, host.allSatisfy({ $0.isASCII && !$0.isWhitespace }),
              !host.contains("%") else { return false }
        let halves = host.components(separatedBy: "::")
        guard halves.count <= 2 else { return false }

        if halves.count == 1 {
            guard let groups = ipv6Groups(halves[0], allowIPv4: true) else { return false }
            return groups.count == 8
        }

        guard let left = ipv6Groups(halves[0], allowIPv4: false),
              let right = ipv6Groups(halves[1], allowIPv4: true) else { return false }
        return left.count + right.count < 8
    }

    /// Возвращает количество 16-битных групп; embedded IPv4 занимает две группы.
    private static func ipv6Groups(_ value: String, allowIPv4: Bool) -> [Int]? {
        if value.isEmpty { return [] }
        let tokens = value.split(separator: ":", omittingEmptySubsequences: false)
        var groups: [Int] = []
        for (index, token) in tokens.enumerated() {
            if token.contains(".") {
                guard allowIPv4, index == tokens.count - 1, let octets = ipv4Groups(String(token)) else {
                    return nil
                }
                groups.append((octets[0] << 8) | octets[1])
                groups.append((octets[2] << 8) | octets[3])
                continue
            }
            guard !token.isEmpty, token.count <= 4,
                  token.allSatisfy({ $0.isASCII && $0.isHexDigit }),
                  let group = Int(token, radix: 16) else { return nil }
            groups.append(group)
        }
        return groups
    }

    private static func ipv4Groups(_ value: String) -> [Int]? {
        let parts = value.split(separator: ".", omittingEmptySubsequences: false)
        guard parts.count == 4 else { return nil }
        var result: [Int] = []
        for part in parts {
            guard !part.isEmpty, part.count <= 3,
                  part.allSatisfy({ $0.isASCII && $0.isNumber }),
                  part.count == 1 || part.first != "0",
                  let octet = Int(part), octet <= 255 else { return nil }
            result.append(octet)
        }
        return result
    }
}
