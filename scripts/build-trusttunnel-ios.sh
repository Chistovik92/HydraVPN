#!/usr/bin/env bash
# Build the pinned in-process TrustTunnel Apple wrapper for HydraTunnel.
# Output (ignored by git): ios/Frameworks/VpnClientFramework.xcframework
# Slices: iOS arm64 + iOS Simulator arm64/x86_64. No macOS slice and no CLI subprocess.
set -euo pipefail

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WORK="${1:-$(mktemp -d)/TrustTunnelClient}"
TRUSTTUNNEL_REF="${TRUSTTUNNEL_REF:-v1.3.0}"
TRUSTTUNNEL_COMMIT="${TRUSTTUNNEL_COMMIT:-232f151ea9864849a422666f1ce73ddc1bb4de3a}"
PYTHON="${PYTHON:-python3}"
BUILD="${TRUSTTUNNEL_IOS_BUILD_DIR:-$WORK/build-hydra-ios}"
DEST="$REPO/ios/Frameworks/VpnClientFramework.xcframework"

[[ "$(uname -s)" == "Darwin" ]] || {
  echo "Ошибка: VpnClientFramework.xcframework можно собрать только на macOS с Xcode" >&2
  exit 1
}
for tool in git cmake ninja xcodebuild xcode-select xcrun lipo otool nm c++filt install_name_tool rustup; do
  command -v "$tool" >/dev/null || { echo "Ошибка: нужен $tool" >&2; exit 1; }
done
command -v "$PYTHON" >/dev/null || { echo "Ошибка: нужен python3" >&2; exit 1; }
xcode-select -p >/dev/null || { echo "Ошибка: выберите Xcode через xcode-select" >&2; exit 1; }

if [[ "${TRUSTTUNNEL_SKIP_GIT:-0}" != "1" ]]; then
  if [[ ! -d "$WORK/.git" ]]; then
    git init -q "$WORK"
    git -C "$WORK" remote add origin https://github.com/TrustTunnel/TrustTunnelClient.git
  fi
  git -C "$WORK" fetch -q --depth 1 origin "$TRUSTTUNNEL_REF"
  git -C "$WORK" checkout -q FETCH_HEAD
fi
[[ "$(git -C "$WORK" rev-parse HEAD)" == "$TRUSTTUNNEL_COMMIT" ]] || {
  echo "Ошибка: TrustTunnelClient HEAD не совпадает с $TRUSTTUNNEL_COMMIT" >&2
  exit 1
}
echo "TrustTunnelClient: $TRUSTTUNNEL_REF ($TRUSTTUNNEL_COMMIT)"

# Strict, idempotent adapter patch. AutoSetup + [listener.socks] is the upstream SOCKS API;
# the framework remains the upstream-supported SHARED VpnClientFramework (native libs link into it).
# Hydra supplies the physical NWInterface index: upstream's TUN network-manager index is not valid
# when sing-box, rather than TrustTunnel, owns the system TUN.
"$PYTHON" - "$WORK" <<'PY'
from pathlib import Path
import sys

root = Path(sys.argv[1])


def replace_once(path: Path, old: str, new: str):
    text = path.read_text(encoding="utf-8")
    if new and new in text:
        return
    if not new and old not in text:
        return
    if text.count(old) != 1:
        raise SystemExit(f"Unexpected upstream contract in {path}: expected exactly one {old!r}")
    path.write_bytes(text.replace(old, new).encode("utf-8"))


header = root / "platform/apple/VpnClient/VpnClient.h"
replace_once(header,
    '#import <Foundation/Foundation.h>\n',
    '#import <Foundation/Foundation.h>\n#include <stdint.h>\n')
replace_once(header,
    '- (instancetype)initWithConfig:(NSString *)config\n',
    '- (nullable instancetype)initWithConfig:(NSString *)config\n')
replace_once(header,
    '- (bool)start:(NEPacketTunnelFlow *)tunnelFlow fallIntoRecovery:(BOOL)fallIntoRecovery;\n',
    '''- (bool)start:(NEPacketTunnelFlow *)tunnelFlow fallIntoRecovery:(BOOL)fallIntoRecovery;
/// AutoSetup creates [listener.socks]. It never touches NEPacketTunnelFlow.
- (bool)startSocks;
/// Physical wifi/cellular/wired interface supplied by Hydra NWPathMonitor; zero fails closed.
- (void)setOutboundInterfaceIndex:(uint32_t)index;
- (void)notifyNetworkChange:(BOOL)available;
''')

source = root / "platform/apple/VpnClient/VpnClient.mm"
# The .mm wraps its whole @implementation in NS_ASSUME_NONNULL_*: an
# unannotated initializer return type there is implicitly nonnull and
# conflicts with the nullable declaration patched into the header above
# (CI 0.8.5-b: "nullability specifier 'nonnull' conflicts with existing
# specifier 'nullable'").
replace_once(source,
    '- (instancetype)initWithConfig:(NSString *)config\n',
    '- (nullable instancetype)initWithConfig:(NSString *)config\n')
replace_once(source, '#import "VpnClient.h"\n', '#import "VpnClient.h"\n#include <atomic>\n')
replace_once(source,
    '''static bool protectSocket(ag::SocketProtectEvent *event) {
    char if_name[IF_NAMESIZE] = "not set";
    uint32_t idx = ag::vpn_network_manager_get_outbound_interface();
''',
    '''static bool protectSocket(ag::SocketProtectEvent *event, uint32_t idx) {
    char if_name[IF_NAMESIZE] = "not set";
    if (idx == 0) {
        errlog(g_logger, "Hydra physical outbound interface is unknown; refusing connection");
        return false;
    }
''')
replace_once(source,
    '''    if (idx == 0) {
        return !ag::vpn_network_manager_get_tunnel_active();
    }
''',
    '')
replace_once(source,
    '''    }
    return true;
}

static _Nullable SecCertificateRef convertCertificate(X509 *cert) {
''',
    '''    } else {
        errlog(g_logger, "Unsupported outbound socket family");
        return false;
    }
    return true;
}

static _Nullable SecCertificateRef convertCertificate(X509 *cert) {
''')
replace_once(source,
    '''    std::unique_ptr<ag::AutoNetworkMonitor> _network_monitor;
    NEPacketTunnelFlow *_tunnelFlow;
''',
    # ObjC ivars cannot carry brace-or-equal initializers (CI 0.8.5-b:
    # "expected ';' at end of declaration list"). +alloc zero-fills the
    # instance, so a zeroed std::atomic<uint32_t> reads as 0 — the documented
    # fail-closed value; setOutboundInterfaceIndex: stores the real NWInterface
    # index before any connection is protected.
    '''    std::unique_ptr<ag::AutoNetworkMonitor> _network_monitor;
    std::atomic<uint32_t> _outboundInterfaceIndex;
    NEPacketTunnelFlow *_tunnelFlow;
''')
replace_once(source,
    '''        ag::vpn_post_quantum_group_set_enabled(trusttunnel_config->post_quantum_group_enabled);
        ag::VpnCallbacks callbacks = {
''',
    '''        ag::vpn_post_quantum_group_set_enabled(trusttunnel_config->post_quantum_group_enabled);
        __weak VpnClient *weakClient = self;
        ag::VpnCallbacks callbacks = {
''')
replace_once(source,
    '''            .protect_handler = [](ag::SocketProtectEvent *event) {
                event->result = protectSocket(event)
                    ? 0
                    : -1;
            },
''',
    '''            .protect_handler = [weakClient](ag::SocketProtectEvent *event) {
                __strong VpnClient *strongClient = weakClient;
                const uint32_t idx = strongClient
                    ? strongClient->_outboundInterfaceIndex.load(std::memory_order_acquire)
                    : 0;
                event->result = protectSocket(event, idx) ? 0 : -1;
            },
''')
replace_once(source,
    '''            .client_output_handler = [self](ag::VpnClientOutputEvent *event) {
                @autoreleasepool {
''',
    '''            .client_output_handler = [weakClient](ag::VpnClientOutputEvent *event) {
                @autoreleasepool {
                    __strong VpnClient *strongClient = weakClient;
                    if (!strongClient || !strongClient->_tunnelFlow) {
                        return;
                    }
''')
replace_once(source,
    '''                    [self->_tunnelFlow writePackets:@[packet] withProtocols:@[@(event->family)]];
''',
    '''                    [strongClient->_tunnelFlow writePackets:@[packet] withProtocols:@[@(event->family)]];
''')
replace_once(source,
    '''- (void)dealloc {
    _network_monitor->stop();
    _network_monitor = nullptr;
}
''',
    '''- (void)dealloc {
    if (_network_monitor) {
        _network_monitor->stop();
        _network_monitor = nullptr;
    }
}
''')
replace_once(source,
    '''- (bool)stop {
    return _native_client->disconnect();
}
''',
    '''- (bool)stop {
    // Upstream disconnect() is an integer status: zero means success.
    return _native_client->disconnect() == 0;
}
''')
replace_once(source,
    '''- (bool)start:(NEPacketTunnelFlow *)tunnelFlow fallIntoRecovery:(BOOL)fallIntoRecovery {
''',
    '''- (bool)startSocks {
    auto error = _native_client->connect(ag::TrustTunnelClient::AutoSetup{},
                                         ag::TrustTunnelClient::ConnectOptions{});
    if (error) {
        errlog(g_logger, "Failed to connect SOCKS client: {}", error->pretty_str());
        return false;
    }
    return true;
}

- (void)setOutboundInterfaceIndex:(uint32_t)index {
    _outboundInterfaceIndex.store(index, std::memory_order_release);
}

- (void)notifyNetworkChange:(BOOL)available {
    _native_client->notify_network_change(available ? ag::VPN_NS_CONNECTED : ag::VPN_NS_NOT_CONNECTED);
}

- (bool)start:(NEPacketTunnelFlow *)tunnelFlow fallIntoRecovery:(BOOL)fallIntoRecovery {
''')

cmake = root / "platform/apple/VpnClient/CMakeLists.txt"
replace_once(cmake,
    '''    set(CMAKE_XCODE_ATTRIBUTE_BITCODE_GENERATION_MODE bitcode CACHE INTERNAL "")
    add_compile_options(-fembed-bitcode)
''',
    '''    # Modern Xcode and HydraVPN use ENABLE_BITCODE=NO.
''')

patched = source.read_text(encoding="utf-8")
for required in ("IP_BOUND_IF", "IPV6_BOUND_IF", "get_interface_address", "bind(event->fd"):
    if required not in patched:
        raise SystemExit(f"Missing required socket protection: {required}")
if "vpn_network_manager_get_outbound_interface" in patched:
    raise SystemExit("TrustTunnel TUN outbound index must not drive Hydra socket protection")
if "return !ag::vpn_network_manager_get_tunnel_active()" in patched:
    raise SystemExit("idx=0 must fail closed, never inherit upstream TUN-state success")
PY

# Conan and Python dependencies stay inside the pinned checkout/venv.
(
  cd "$WORK"
  "$PYTHON" -m venv env
  # shellcheck disable=SC1091
  source env/bin/activate
  python -m pip install -q -r requirements.txt 'conan~=2.12'
  export CONAN_HOME="${CONAN_HOME:-$WORK/.conan2}"
  export CARGO_NET_GIT_FETCH_WITH_CLI="${CARGO_NET_GIT_FETCH_WITH_CLI:-true}"
  if [[ "${SKIP_CONAN_BOOTSTRAP:-0}" != "1" ]]; then
    python scripts/bootstrap_conan_deps.py
  fi
)
# shellcheck disable=SC1091
source "$WORK/env/bin/activate"
export CONAN_HOME="${CONAN_HOME:-$WORK/.conan2}"
export TT_CLIENT_VERSION="${TRUSTTUNNEL_REF#v}"
rm -rf "$BUILD"

# rust-toolchain.toml корня чекаута пинит канал (1.95). GitHub macOS-раннеры
# поставляют toolchain без Apple-таргетов, а cargo запускается CMake'ом из
# подкаталогов $WORK — rustup резолвит toolchain по cwd вверх до $WORK и
# авто-устанавливает пиннутый канал БЕЗ таргетов (CI 0.8.5-a/0.8.5-b: E0463
# "can't find crate for `core`", "the `aarch64-apple-ios` target may not be
# installed"). Поэтому target add обязан выполняться из $WORK: тогда таргеты
# попадают в тот же toolchain, что увидит cargo.
(
  cd "$WORK"
  rustup target add aarch64-apple-ios aarch64-apple-ios-sim x86_64-apple-ios \
    || { echo "Ошибка: не удалось установить Rust-таргеты Apple" >&2; exit 1; }
)

build_slice() {
  local slice="$1" target_os="$2" sysroot="$3" arch="$4"
  local dir="$BUILD/framework-$slice"
  cmake -S "$WORK/platform/apple/VpnClient" -B "$dir" -GNinja \
    -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_SYSTEM_NAME=iOS \
    -DCMAKE_OSX_SYSROOT="$sysroot" \
    -DCMAKE_OSX_ARCHITECTURES="$arch" \
    -DCMAKE_OSX_DEPLOYMENT_TARGET=17.0 \
    -DCMAKE_CXX_FLAGS=-stdlib=libc++ \
    -DCMAKE_XCODE_ATTRIBUTE_DEBUG_INFORMATION_FORMAT=dwarf \
    -DTARGET_OS:STRING="$target_os"
  cmake --build "$dir" --target VpnClientFramework --verbose
}

build_slice ios ios iphoneos arm64
build_slice iphonesimulator-arm64 iphonesimulator iphonesimulator arm64
build_slice iphonesimulator-x86_64 iphonesimulator iphonesimulator x86_64

# Match the official dynamic framework layout; combine only the two simulator architectures.
mkdir -p "$BUILD/framework-iphonesimulator"
cp -R "$BUILD/framework-iphonesimulator-arm64/VpnClientFramework.framework" \
  "$BUILD/framework-iphonesimulator/VpnClientFramework.framework"
lipo -create \
  "$BUILD/framework-iphonesimulator-arm64/VpnClientFramework.framework/VpnClientFramework" \
  "$BUILD/framework-iphonesimulator-x86_64/VpnClientFramework.framework/VpnClientFramework" \
  -output "$BUILD/framework-iphonesimulator/VpnClientFramework.framework/VpnClientFramework.fat"
mv "$BUILD/framework-iphonesimulator/VpnClientFramework.framework/VpnClientFramework.fat" \
  "$BUILD/framework-iphonesimulator/VpnClientFramework.framework/VpnClientFramework"

# Xcode embed+sign требует предсказуемый install name; не оставляем абсолютный build path.
for binary in \
  "$BUILD/framework-ios/VpnClientFramework.framework/VpnClientFramework" \
  "$BUILD/framework-iphonesimulator/VpnClientFramework.framework/VpnClientFramework"; do
  install_name_tool -id @rpath/VpnClientFramework.framework/VpnClientFramework "$binary"
done

for binary in \
  "$BUILD/framework-ios/VpnClientFramework.framework/VpnClientFramework" \
  "$BUILD/framework-iphonesimulator/VpnClientFramework.framework/VpnClientFramework"; do
  # otool -hv prints the Mach filetype without the literal "MH_DYLIB" string on
  # Xcode 16 runners (CI 0.8.5-b: three slices linked with -dynamiclib, yet this
  # grep never matched). The release asset gate (scripts/check-release-assets.sh,
  # green in 0.8.4 releases) verifies "dynamic library" via `file -b`, so the
  # same wording is used here.
  file -b "$binary" | grep 'dynamically linked shared library' >/dev/null \
    || { echo "Ошибка: $binary не dynamic framework ($(file -b "$binary"))" >&2; exit 1; }
  nm -u "$binary" | c++filt | grep -E 'ag::TrustTunnelClient|trusttunnel_deeplink_' && {
    echo "Ошибка: unresolved TrustTunnel symbols в $binary" >&2
    exit 1
  }
  # grep -q exits on the first match; nm then dies with SIGPIPE
  # ("LLVM ERROR: IO failure on output stream: Broken pipe") and under
  # `set -o pipefail` the whole pipeline fails although the symbol WAS
  # found (CI 0.8.5-b run 46320309109). grep without -q drains the pipe
  # instead; the exit code is identical.
  nm -gU "$binary" | grep '_OBJC_CLASS_\$_VpnClient' >/dev/null || {
    echo "Ошибка: нет exported Objective-C class VpnClient в $binary" >&2
    exit 1
  }
done
lipo -info "$BUILD/framework-ios/VpnClientFramework.framework/VpnClientFramework" | grep arm64 >/dev/null
SIM_INFO="$(lipo -info "$BUILD/framework-iphonesimulator/VpnClientFramework.framework/VpnClientFramework")"
[[ "$SIM_INFO" == *arm64* && "$SIM_INFO" == *x86_64* ]] || { echo "Ошибка: $SIM_INFO" >&2; exit 1; }

mkdir -p "$REPO/ios/Frameworks"
# Xcode 16.4 xcodebuild validates that -output ends with the literal extension
# 'xcframework' (CI 0.8.5-b run 46323136205: "the output path must end with the
# extension 'xcframework'" for DEST.tmp). Build under a temp path that carries
# the extension, then move into place - same atomicity as before.
XCTMP="$BUILD/VpnClientFramework.xcframework"
rm -rf "$XCTMP"
xcodebuild -create-xcframework \
  -framework "$BUILD/framework-ios/VpnClientFramework.framework" \
  -framework "$BUILD/framework-iphonesimulator/VpnClientFramework.framework" \
  -output "$XCTMP"
rm -rf "$DEST"
mv "$XCTMP" "$DEST"
echo "Готово: dynamic ios/Frameworks/VpnClientFramework.xcframework (iOS + Simulator)."
echo "Xcode target должен embed+sign framework; LD_RUNPATH_SEARCH_PATHS=@executable_path/Frameworks."
