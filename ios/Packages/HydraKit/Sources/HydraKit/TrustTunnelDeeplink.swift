import Foundation

/// Чистый Swift-декодер официального TrustTunnel deep-link.
///
/// Источник схемы: TrustTunnelClient 232f151e (`trusttunnel/deeplink-ffi`) и его
/// pinned `trusttunnel-deeplink` v1.3.1-rc.1 (`DEEP_LINK.md`, `decode.rs`, `varint.rs`).
/// Это TLV с TLS/QUIC varint и base64url без padding. Сетевых вызовов нет.
enum TrustTunnelDeeplink {
    struct Decoded {
        var hostname: String?
        var addresses: [String] = []
        var username: String?
        var password: String?
        var clientRandom: String?
        var clientRandomAuthKey: String?
        var tlsProfile = "chrome"
        var customSni: String?
        var hasIpv6 = true
        var skipVerification = false
        var certificate: String?
        var upstreamProtocol = "http2"
        var antiDpi = false
        var name: String?
        var dnsUpstreams: [String] = []
        var subscriptionUrl: String?
    }

    /// Upstream требует поддерживать как минимум 8 KiB, но не задаёт максимум.
    /// Локальный предел 1 MiB защищает импорт от неограниченного выделения памяти.
    static let maxPayloadBytes = 1_048_576
    private static let maxEncodedBytes = ((maxPayloadBytes + 2) / 3) * 4
    private static let currentVersion: UInt64 = 2

    /// `body` — часть после `://`: `?<base64url>` или legacy `<base64url>`.
    static func decode(_ body: String) -> Decoded? {
        let encoded = body.hasPrefix("?") ? String(body.dropFirst()) : body
        guard !encoded.isEmpty, encoded.utf8.count <= maxEncodedBytes,
              encoded.allSatisfy({ $0.isASCII && ($0.isLetter || $0.isNumber || $0 == "-" || $0 == "_") }),
              encoded.count % 4 != 1,
              let payload = decodeBase64Url(encoded), payload.count <= maxPayloadBytes else { return nil }
        return decodePayload(payload)
    }

    private static func decodeBase64Url(_ encoded: String) -> [UInt8]? {
        var standard = encoded.replacingOccurrences(of: "-", with: "+")
            .replacingOccurrences(of: "_", with: "/")
        standard += String(repeating: "=", count: (4 - standard.count % 4) % 4)
        guard let data = Data(base64Encoded: standard) else { return nil }
        // Foundation может принимать ненулевые unused bits; upstream base64 crate их отклоняет.
        let canonical = data.base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
        guard canonical == encoded else { return nil }
        return [UInt8](data)
    }

    private static func decodePayload(_ payload: [UInt8]) -> Decoded? {
        var result = Decoded(hostname: nil)
        var offset = 0
        while offset < payload.count {
            guard let tag = varint(payload, at: offset) else { return nil }
            offset = tag.next
            guard let length = varint(payload, at: offset) else { return nil }
            offset = length.next
            guard length.value <= UInt64(payload.count - offset) else { return nil }
            let count = Int(length.value)
            let value = Array(payload[offset..<(offset + count)])
            offset += count

            switch tag.value {
            case 0x00:
                guard let version = varint(value, at: 0), version.next == value.count,
                      version.value <= currentVersion else { return nil }
            case 0x01:
                guard let text = string(value) else { return nil }
                result.hostname = text
            case 0x02:
                guard let text = string(value), TrustTunnelValidation.address(text) != nil else { return nil }
                result.addresses.append(text)
            case 0x03:
                guard let text = string(value) else { return nil }
                result.customSni = text
            case 0x04:
                guard let flag = boolean(value) else { return nil }
                result.hasIpv6 = flag
            case 0x05:
                guard let text = string(value) else { return nil }
                result.username = text
            case 0x06:
                guard let text = string(value) else { return nil }
                result.password = text
            case 0x07:
                guard let flag = boolean(value) else { return nil }
                result.skipVerification = flag
            case 0x08:
                guard let pem = derToPem(value) else { return nil }
                result.certificate = pem
            case 0x09:
                guard value.count == 1 else { return nil }
                switch value[0] {
                case 0x01: result.upstreamProtocol = "http2"
                case 0x02: result.upstreamProtocol = "http3"
                default: return nil
                }
            case 0x0A:
                guard let flag = boolean(value) else { return nil }
                result.antiDpi = flag
            case 0x0B:
                guard let text = string(value), TrustTunnelValidation.clientRandom(text) else { return nil }
                result.clientRandom = text
            case 0x0C:
                guard let text = string(value) else { return nil }
                result.name = text
            case 0x0D:
                guard let values = stringArray(value) else { return nil }
                result.dnsUpstreams = values
            case 0x0E:
                guard let text = string(value) else { return nil }
                result.subscriptionUrl = text
            case 0x0F:
                guard let text = string(value), TrustTunnelValidation.authKey(text) else { return nil }
                result.clientRandomAuthKey = text
            case 0x10:
                guard value.count == 1, let profile = tlsProfile(value[0]) else { return nil }
                result.tlsProfile = profile
            default:
                // DEEP_LINK.md: неизвестные теги обязательно пропускаются.
                continue
            }
        }

        if let subscription = result.subscriptionUrl {
            guard subscription.hasPrefix("https://") else { return nil }
        } else {
            guard let hostname = result.hostname, !hostname.isEmpty,
                  !result.addresses.isEmpty,
                  let username = result.username, !username.isEmpty,
                  let password = result.password, !password.isEmpty else { return nil }
        }
        return result
    }

    private static func varint(_ data: [UInt8], at offset: Int) -> (value: UInt64, next: Int)? {
        guard offset >= 0, offset < data.count else { return nil }
        let width = 1 << Int(data[offset] >> 6)
        guard width <= data.count - offset else { return nil }
        var value = UInt64(data[offset] & 0x3F)
        if width > 1 {
            for index in 1..<width {
                value = (value << 8) | UInt64(data[offset + index])
            }
        }
        return (value, offset + width)
    }

    private static func string(_ value: [UInt8]) -> String? {
        String(data: Data(value), encoding: .utf8)
    }

    private static func boolean(_ value: [UInt8]) -> Bool? {
        guard value.count == 1, value[0] == 0 || value[0] == 1 else { return nil }
        return value[0] == 1
    }

    private static func stringArray(_ value: [UInt8]) -> [String]? {
        var result: [String] = []
        var offset = 0
        while offset < value.count {
            guard let length = varint(value, at: offset) else { return nil }
            offset = length.next
            guard length.value <= UInt64(value.count - offset) else { return nil }
            let count = Int(length.value)
            guard let text = string(Array(value[offset..<(offset + count)])) else { return nil }
            result.append(text)
            offset += count
        }
        return result
    }

    private static func tlsProfile(_ value: UInt8) -> String? {
        switch value {
        case 0x00: return "chrome"
        case 0x01: return "chrome_canary"
        case 0x02: return "safari"
        case 0x03: return "firefox"
        case 0x04: return "okhttp"
        case 0x05: return "openssl"
        case 0x06: return "boringssl"
        default: return nil
        }
    }

    /// DER chain → PEM, как `trusttunnel_deeplink::cert::der_to_pem`.
    private static func derToPem(_ data: [UInt8]) -> String? {
        guard !data.isEmpty else { return nil }
        var blocks: [String] = []
        var offset = 0
        while offset < data.count {
            guard data[offset] == 0x30 else { return nil }
            guard let length = asn1Length(data, at: offset + 1) else { return nil }
            guard length.value <= data.count - length.next else { return nil }
            let end = length.next + length.value
            let base64 = Data(data[offset..<end]).base64EncodedString()
            var lines: [String] = []
            for start in stride(from: 0, to: base64.count, by: 64) {
                let lower = base64.index(base64.startIndex, offsetBy: start)
                let upper = base64.index(lower, offsetBy: min(64, base64.count - start))
                lines.append(String(base64[lower..<upper]))
            }
            blocks.append("-----BEGIN CERTIFICATE-----\n\(lines.joined(separator: "\n"))\n-----END CERTIFICATE-----")
            offset = end
        }
        return blocks.joined(separator: "\n") + "\n"
    }

    private static func asn1Length(_ data: [UInt8], at offset: Int) -> (value: Int, next: Int)? {
        guard offset < data.count else { return nil }
        let first = data[offset]
        if first < 0x80 { return (Int(first), offset + 1) }
        let count = Int(first & 0x7F)
        guard count > 0, count <= MemoryLayout<Int>.size, count <= data.count - offset - 1 else { return nil }
        var value = 0
        for index in 0..<count {
            let byte = Int(data[offset + 1 + index])
            guard value <= (Int.max - byte) / 256 else { return nil }
            value = value * 256 + byte
        }
        return (value, offset + 1 + count)
    }
}
