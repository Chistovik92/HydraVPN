import Foundation

/**
 * Профиль домена сервера (0.8.6-a2) — как в панели Hiddify (`DomainType`): `direct`, `cdn`, `relay`.
 *
 * Это свойство самого сервера — каким способом выдан его домен, — а не маршрут для трафика пользователя.
 * - `direct` — домен указывает прямо на сервер, сертификат свой (или REALITY без домена);
 * - `cdn` — домен обслуживает CDN (Cloudflare и аналоги), трафик до сервера идёт через неё;
 * - `relay` — цепочка «переход → выходной узел»: сервер доступен через другой узел Hydra;
 * - `reality` — своего домена и сертификата нет, маскировка под чужой SNI.
 *
 * Профиль хранится в `ServerProfile.extra.domain_profile`; если подписка его не принесла — выводится по адресу
 * и параметрам подключения (`DomainProfiles.infer`). Ручной выбор всегда сильнее вывода.
 * Порт `DomainProfile` / `DomainProfiles` с Android — те же id, тот же ключ, тот же параметр ссылки.
 */
public enum DomainProfile: String, CaseIterable, Codable, Sendable {
    case direct, cdn, relay, reality

    /// id как на Android и в `extra` / ссылке (`direct`, `cdn`, `relay`, `reality`).
    public var id: String { rawValue }

    /// Подпись в строке сервера — как `DomainProfile.name` на Android (`CDN`, `RELAY`, `REALITY`).
    public var tag: String { rawValue.uppercased() }

    /// Профиль по id (без учёта регистра и краевых пробелов); nil — неизвестный или пустой id.
    public init?(id: String?) {
        guard let id else { return nil }
        guard let v = DomainProfile(rawValue: id.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()) else { return nil }
        self = v
    }
}

public struct LinkDomain: Equatable, Sendable {
    /// Профиль домена, записанный в ссылке (nil — в ссылке профиля нет).
    public let profile: DomainProfile?
    /// Имя без метки Hiddify (nil — имя не меняется).
    public let name: String?

    public init(profile: DomainProfile?, name: String?) {
        self.profile = profile
        self.name = name
    }
}

public enum DomainProfiles {
    /// Ключ профиля в `ServerProfile.extra`.
    public static let key = "domain_profile"

    /// Параметр ссылки с профилем домена (`?dp=cdn`): Hydra добавляет его при экспорте и читает при импорте.
    public static let linkParam = "dp"

    /// Домены, которые всегда обслуживает CDN Cloudflare.
    private static let cdnSuffixes = ["workers.dev", "pages.dev", "trycloudflare.com", "workers.cloudflare.com"]

    /// Порты, на которых CDN принимает HTTPS/HTTP-трафик.
    private static let cdnPorts: Set<Int> = [80, 443, 2052, 2053, 2082, 2083, 2086, 2087, 2095, 2096, 8080, 8443, 8880]

    /// Параметры подключения, с которыми домен обычно стоит за CDN.
    private static let cdnTransports: Set<String> = ["ws", "grpc", "httpupgrade", "h2", "xhttp", "http", "splithttp"]

    /// Профиль сервера: ручной выбор из `extra`, иначе вывод по адресу и параметрам.
    public static func of(_ p: ServerProfile) -> DomainProfile { stored(p) ?? infer(p) }

    /// Профиль, записанный в `extra` (подпиской или вручную); nil — не записан.
    public static func stored(_ p: ServerProfile) -> DomainProfile? { DomainProfile(id: value(p.extraObject, key)) }

    /// Вывод профиля по тому, что уже известно о сервере.
    public static func infer(_ p: ServerProfile) -> DomainProfile {
        if isReality(p) { return .reality }
        if viaOf(p) != nil { return .relay }
        if isCdn(p) { return .cdn }
        return .direct
    }

    /// Профиль домена сервера в стиле Hiddify (`DomainType`): `fake` — REALITY, `sub_link_only` не различается.
    public static func fromHiddify(_ type: String?) -> DomainProfile? {
        switch type?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
        case "direct": .direct
        case "cdn": .cdn
        case "relay": .relay
        case "fake": .reality
        default: nil
        }
    }

    /// Ручной выбор профиля из ссылки: параметр `dp=` либо метка Hiddify в имени («Имя | CDN | …»).
    private static let linkDp = #"[?&]dp=([a-zA-Z]+)"#

    /// Группа 1 всех вхождений шаблона.
    private static func matches(_ pattern: String, _ s: String) -> [String] {
        // Шаблон — литерал, компилируется всегда.
        let re = try! NSRegularExpression(pattern: pattern)
        return re.matches(in: s, options: [], range: NSRange(s.startIndex..., in: s)).compactMap {
            Range($0.range(at: 1), in: s).map { String(s[$0]) }
        }
    }

    /// `java.net.URLDecoder.decode(…, "UTF-8")`: `+` — пробел; битая `%`-последовательность — пустая строка.
    private static func decodeFragment(_ s: String) -> String {
        s.replacingOccurrences(of: "+", with: " ").removingPercentEncoding ?? ""
    }

    private static let blanks = CharacterSet.whitespacesAndNewlines

    /// Профиль домена из ссылки (0.8.6-b): параметр `dp=` сильнее; иначе метка в имени, как её пишет Hiddify-Manager
    /// (`Сервер | CDN |`, `| RELAY |`, `| DIRECT |`, `| FAKE |`). nil — в ссылке профиля нет, имя не меняется.
    public static func fromLink(_ link: String) -> LinkDomain {
        let query = matches(linkDp, link).first.flatMap { DomainProfile(id: $0) }
        let fragment = decodeFragment(link.lastIndex(of: "#").map { String(link[link.index(after: $0)...]) } ?? "")
            .trimmingCharacters(in: blanks)
        // имя «Сервер | CDN | CHAIN(x)» → профиль CDN, имя «Сервер | CHAIN(x)»; нескольких меток — последняя
        let parts = fragment.split(separator: "|").map { $0.trimmingCharacters(in: blanks) }.filter { !$0.isEmpty }
        let byTitle = parts.compactMap { fromHiddify($0.lowercased()) }.last
        let clean = parts.filter { fromHiddify($0.lowercased()) == nil }.joined(separator: " | ")
        return LinkDomain(profile: query ?? byTitle, name: clean != fragment && !clean.isEmpty ? clean : nil)
    }

    /// Дописать ручной выбор профиля в ссылку (`&dp=cdn`), если она уже несёт параметры и профиля в ней нет.
    public static func decorate(_ p: ServerProfile, _ link: String?) -> String? {
        guard let stored = stored(p) else { return link }
        guard let link, let q = link.firstIndex(of: "?"), matches(linkDp, link).isEmpty else { return link }
        var out = link
        out.insert(contentsOf: "\(linkParam)=\(stored.id)&", at: link.index(after: q))
        return out
    }

    /// Записать выбор профиля; nil — убрать запись и снова выводить автоматически.
    public static func with(_ p: ServerProfile, _ profile: DomainProfile?) -> ServerProfile {
        var q = p
        var o = p.extraObject
        if let profile { o[key] = profile.id } else { o.removeValue(forKey: key) }
        q.extra = LinkParser.json(o)
        return q
    }

    /// REALITY: включена в профиле (security или ключ реальности в `extra`).
    public static func isReality(_ p: ServerProfile) -> Bool {
        if p.security.caseInsensitiveCompare("reality") == .orderedSame { return true }
        let e = p.extraObject
        return e["reality_pbk"] != nil && !value(e, "reality_pbk").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    /// Домен за CDN: известный домен Cloudflare либо CDN-порт с транспортом, который CDN умеет проксировать.
    public static func isCdn(_ p: ServerProfile) -> Bool {
        var host = p.address.trimmingCharacters(in: .whitespacesAndNewlines)
        while host.hasSuffix(".") { host.removeLast() }
        host = host.lowercased()
        if host.isEmpty || isIpAddress(host) { return false }
        if cdnSuffixes.contains(where: { host == $0 || host.hasSuffix("." + $0) }) { return true }
        let e = p.extraObject
        let behindCdnHost = ["ws_host", "host", "http_host"].contains {
            !value(e, $0).trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }
        let sniDiffers = !p.sni.isEmpty && p.sni.lowercased() != host
        return cdnPorts.contains(p.port) && (behindCdnHost || sniDiffers) && cdnTransports.contains(p.transport.lowercased())
    }

    /// Адрес — голый IP (IPv4 или IPv6): за CDN такой адрес не используется.
    public static func isIpAddress(_ host: String) -> Bool {
        if host.contains(":") { return true }
        let parts = host.split(separator: ".", omittingEmptySubsequences: false)
        return parts.count == 4 && parts.allSatisfy { part in
            !part.isEmpty && part.allSatisfy(\.isNumber) && (Int(part) ?? 999) <= 255
        }
    }

    /// Строковое значение `extra` (как `JSONObject.optString`: число тоже строкой); пусто — ключа нет.
    private static func value(_ e: [String: Any], _ k: String) -> String {
        if let v = e[k] as? String { return v }
        if let n = e[k] as? NSNumber { return n.stringValue }
        return ""
    }
}
