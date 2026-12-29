import Foundation
import XCTest
@testable import HydraKit

/// Vectors added by the iOS audit (0.8.7): the first resolver may be an IPv6 literal in brackets,
/// like in Kotlin `SlipstreamLink.parse` (linkHost(uri.host) re-wraps the bare host from UriParser).
final class SlipstreamLinkAuditTests: XCTestCase {
    func testIpv6FirstResolverKeepsItsPort() throws {
        let p = try XCTUnwrap(SlipstreamLink.parse("slipstream://tunnel.example.com@[2001:db8::1]:5353#v6"))
        XCTAssertEqual(p.address, "2001:db8::1")
        XCTAssertEqual(p.port, 5353)
        XCTAssertEqual(SlipstreamLink.resolvers(p).map { "\($0.host):\($0.port)" }, ["2001:db8::1:5353"])
        XCTAssertEqual(SlipstreamLink.build(p), "slipstream://tunnel.example.com@[2001:db8::1]:5353#v6")
        XCTAssertEqual(SlipstreamLink.parse(SlipstreamLink.build(p)!), p)
    }

    /// `[v6]` without a port is a broken string in `splitResolver` on both platforms (Kotlin
    /// `SlipstreamLinkTest`: «скобки без порта — битая строка»): the iOS side used to accept it as a bare
    /// address with port 53, silently diverging from Android/desktop.
    func testIpv6FirstResolverWithoutPortIsRejectedLikeKotlin() {
        XCTAssertNil(SlipstreamLink.parse("slipstream://tunnel.example.com@[2001:db8::1]"))
        XCTAssertNil(SlipstreamLink.parse("slipstream://tunnel.example.com@[2001:db8::1]#v6"))
    }

    /// An extra resolver given as a bracketed IPv6 is unaffected by the fix (it was always parsed by
    /// `splitResolver` directly) — the profile still round-trips through `build`/`parse`.
    func testIpv6ExtraResolverRoundTrips() throws {
        let p = try XCTUnwrap(SlipstreamLink.parse("slipstream://tunnel.example.com@1.1.1.1?r=[2001:db8::1]:53#v6"))
        XCTAssertEqual(SlipstreamLink.resolvers(p).map { "\($0.host):\($0.port)" }, ["1.1.1.1:53", "2001:db8::1:53"])
        XCTAssertEqual(SlipstreamLink.parse(SlipstreamLink.build(p)!), p)
    }
}
