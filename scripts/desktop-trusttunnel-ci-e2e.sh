#!/usr/bin/env bash
# Mandatory hermetic TrustTunnel CI E2E (no local ignored credentials):
#   production TrustTunnelArgs/client.args + native DesktopConfig -> downloaded production
#   trusttunnel + sing-box -> official local TrustTunnel endpoint -> real public 204 probe.
# Upstream publishes no Windows endpoint build (POSIX-only core), so on Windows the same
# pinned official linux-x86_64 endpoint runs inside a dedicated imported WSL1 distro and
# answers on 127.0.0.1: WSL1 shares the host network stack, so the production client's
# interface-bound sockets still reach loopback over TCP and QUIC/UDP (probed), while a
# WSL2 endpoint behind the VM NAT address is unreachable from them (probed: the bound
# SYN leaves via the physical NIC and blackholes) and the WSL localhost relay forwards
# TCP only. WSL1 also needs no nested virtualization.
#
# Usage: bash scripts/desktop-trusttunnel-ci-e2e.sh <target> <windows|linux|macos>
# Both protocols and both modes run twice. The first run includes endpoint-loss/no-fallback;
# the second proves a clean restart. There are deliberately no skip switches.
set -euo pipefail

TARGET="${1:?target is required: windows-x64|linux-x64|linux-arm64|macos-arm64|macos-x64}"
OS_NAME="${2:?OS is required: windows|linux|macos}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
case "$TARGET" in
  windows-x64) [[ "$OS_NAME" == windows ]] || { echo "::error::target/OS mismatch" >&2; exit 2; } ;;
  linux-x64|linux-arm64) [[ "$OS_NAME" == linux ]] || { echo "::error::target/OS mismatch" >&2; exit 2; } ;;
  macos-arm64|macos-x64) [[ "$OS_NAME" == macos ]] || { echo "::error::target/OS mismatch" >&2; exit 2; } ;;
  *) echo "::error::unsupported target: $TARGET" >&2; exit 2 ;;
esac

RESOURCES="$ROOT/desktop/build/hydra-app-resources/$TARGET"
EXE=""
[[ "$OS_NAME" == windows ]] && EXE=".exe"
CLIENT="$RESOURCES/trusttunnel$EXE"
SB="$RESOURCES/sing-box$EXE"
URL="https://www.gstatic.com/generate_204"
ENDPOINT_VERSION="1.3.1"

if [[ "$OS_NAME" == windows ]]; then
  PYTHON="${PYTHON:-python}"
  CURL="${CURL:-curl.exe}"
else
  PYTHON="${PYTHON:-python3}"
  CURL="${CURL:-curl}"
fi
for cmd in "$PYTHON" "$CURL" openssl gradle awk grep sed; do
  command -v "$cmd" >/dev/null 2>&1 || { echo "::error::required command is missing: $cmd" >&2; exit 2; }
done
[[ -f "$CLIENT" && -f "$SB" ]] || {
  echo "::error::production resources are missing under desktop/build/hydra-app-resources/$TARGET" >&2
  exit 2
}
chmod +x "$CLIENT" "$SB" 2>/dev/null || true

# A unique, ignored workspace is never shared with (or removed from) another run.
# On Windows it lives inside the checkout on purpose: GitHub maps Git-Bash /tmp to
# the 8.3 short RUNNER~1 path, which the WSL1 drvfs mount may refuse to resolve,
# while the repo root is a clean long path visible as /mnt/<drive>/... in the distro.
WORK="$(mktemp -d "$ROOT/desktop/build/trusttunnel-ci-e2e-$TARGET.XXXXXXXX")"
SECRETS="$WORK/secrets"
DOWNLOADS="$WORK/downloads"
mkdir -p "$SECRETS" "$DOWNLOADS"
umask 077

RUN=""
LOG=""
EP_WORK=""
PROFILE=""
PROTO=""
MODE=""
ATTEMPT=""
ENDPOINT=""
WSL_DISTRO="hydra-tt-e2e"
WSL_ROOTFS_URL="https://cloud-images.ubuntu.com/wsl/releases/noble/current/ubuntu-noble-wsl-amd64-wsl.rootfs.tar.gz"
WSL_ROOTFS_SHA="8251e27ffff381a4af5f41dcb94d867de3e0d9774a9241908ab34555d99315ea"
SB_PID=""
CLIENT_PID=""
ENDPOINT_PID=""
SB_PRIVILEGED=""
PROBE_CODE=""
PROBE_RC=0
ORIGINAL_JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-}"
PRIVATE_FILES=()

fail() {
  echo "::error::$*" >&2
  return 1
}

native_path() {
  if [[ "$OS_NAME" == windows ]]; then cygpath -w "$1"; else "$PYTHON" - "$1" <<'PY'
import os, sys
print(os.path.abspath(sys.argv[1]))
PY
  fi
}

sha256() {
  "$PYTHON" - "$1" <<'PY'
import hashlib, sys
h = hashlib.sha256()
with open(sys.argv[1], "rb") as f:
    for block in iter(lambda: f.read(1024 * 1024), b""):
        h.update(block)
print(h.hexdigest())
PY
}

fetch_pinned() { # url, destination, expected SHA-256
  local url="$1" file="$2" expected="$3" actual
  rm -f "$file.tmp"
  "$CURL" -fL --retry 3 --retry-all-errors --connect-timeout 20 --max-time 600 \
    -o "$file.tmp" "$url" || fail "download failed: $url"
  actual="$(sha256 "$file.tmp")"
  [[ "$actual" == "$expected" ]] || fail "SHA-256 mismatch for ${url##*/}: $actual (expected $expected)"
  mv "$file.tmp" "$file"
  echo "    pinned asset verified: ${url##*/}"
}

extract_tar_safe() { # Verified tar.gz, destination; reject traversal and links.
  "$PYTHON" - "$1" "$2" <<'PY'
import os, pathlib, sys, tarfile
archive, destination = sys.argv[1:3]
root = pathlib.Path(destination).resolve()
with tarfile.open(archive, "r:gz") as tar:
    members = tar.getmembers()
    for member in members:
        path = pathlib.PurePosixPath(member.name)
        if path.is_absolute() or ".." in path.parts or member.issym() or member.islnk():
            raise SystemExit(f"unsafe archive member: {member.name}")
    tar.extractall(root)
PY
}

wsl_bash() { # One shell string inside the pinned distro. The string must not start with
  # "/" so MSYS does not rewrite it into a Windows path (probed: only standalone
  # leading-slash arguments are converted).
  wsl.exe -d "$WSL_DISTRO" -e bash -c "$1"
}

wsl_path_u() { # MSYS path -> distro path under the drvfs mount (e.g. /mnt/c/...).
  wsl.exe -d "$WSL_DISTRO" -e wslpath -u "$(cygpath -w "$1")" | tr -d '\r'
}

setup_windows_wsl() { # Import the pinned Ubuntu noble WSL1 distro if needed.
  # WSL1, not WSL2: the production client binds its outbound sockets to the physical
  # interface (NETWORK_MANAGER set_outbound_interface), so a WSL2 endpoint behind the
  # VM NAT address is unreachable — the bound SYN leaves via the physical NIC and
  # blackholes (probed). WSL1 shares the host network stack: the endpoint answers on
  # 127.0.0.1 over TCP and QUIC/UDP (probed), and no nested virtualization is needed.
  # The distro store lives under LOCALAPPDATA, not the checkout: WSL1 keeps Linux file
  # metadata in NTFS extended attributes, and the GitHub Actions D: workspace turns
  # ReFS (no EAs) from 2026-11-30, while the OS drive stays NTFS. The store persists,
  # so repeated local runs reuse it; CI machines are ephemeral and reimport every time.
  command -v wsl.exe >/dev/null 2>&1 || fail "WSL1 is required to run the official Linux endpoint on Windows"
  local store
  store="$(cygpath -u "$LOCALAPPDATA")/HydraVPN-trusttunnel-e2e/wsl1-$TARGET"
  mkdir -p "$store"
  local rootfs="$DOWNLOADS/ubuntu-noble-wsl.rootfs.tar.gz"
  local kernel=""
  if wsl.exe -l -q 2>/dev/null | tr -d '\0\r' | grep -qx "$WSL_DISTRO"; then
    kernel="$(wsl_bash 'uname -r' 2>/dev/null | tr -d '\r')"
  fi
  if [[ "$kernel" != *-Microsoft ]] \
    || [[ ! -f "$store/rootfs.sha" || "$(cat "$store/rootfs.sha" 2>/dev/null)" != "$WSL_ROOTFS_SHA" ]]; then
    wsl.exe --unregister "$WSL_DISTRO" >/dev/null 2>&1 || true
    fetch_pinned "$WSL_ROOTFS_URL" "$rootfs" "$WSL_ROOTFS_SHA"
    wsl.exe --import "$WSL_DISTRO" "$(cygpath -w "$store/distro")" \
      "$(cygpath -w "$rootfs")" --version 1 >/dev/null \
      || fail "wsl --import --version 1 of the pinned Ubuntu noble rootfs failed"
    printf '%s\n' "$WSL_ROOTFS_SHA" > "$store/rootfs.sha"
  else
    echo "    reusing pinned WSL1 distro $WSL_DISTRO"
  fi
  wsl_bash 'true' >/dev/null 2>&1 || fail "pinned WSL1 distro $WSL_DISTRO does not run"
  [[ "$(wsl_bash 'uname -r' | tr -d '\r')" == *-Microsoft ]] \
    || fail "$WSL_DISTRO is not a WSL1 distro; the endpoint must share the host network stack"
  echo "    official endpoint will run in WSL1 distro $WSL_DISTRO on 127.0.0.1"
}

acquire_endpoint() {
  local asset sha
  case "$TARGET" in
    # Upstream publishes no Windows endpoint build (POSIX-only core); Windows runs this
    # same pinned official linux-x86_64 build inside WSL1 (see setup_windows_wsl).
    linux-x64|windows-x64)
      asset="trusttunnel-v$ENDPOINT_VERSION-linux-x86_64.tar.gz"
      sha="29fd330eafab37eb8ab668dcbd57aa8f99b46e26b268e5dc9b416a483fadca97" ;;
    linux-arm64)
      asset="trusttunnel-v$ENDPOINT_VERSION-linux-aarch64.tar.gz"
      sha="b82795893d50ea1ffe92fe5712d14282a024e87ee968cca25afdc4cb0aae6238" ;;
    macos-arm64|macos-x64)
      asset="trusttunnel-v$ENDPOINT_VERSION-macos-universal.tar.gz"
      sha="d99f7ec8f363835469e658c2120e9b17190928bb525093504592896c1756f652" ;;
  esac
  local archive="$DOWNLOADS/$asset" out="$WORK/endpoint-release"
  fetch_pinned "https://github.com/TrustTunnel/TrustTunnel/releases/download/v$ENDPOINT_VERSION/$asset" \
    "$archive" "$sha"
  mkdir -p "$out"
  extract_tar_safe "$archive" "$out"
  ENDPOINT="$out/trusttunnel-v$ENDPOINT_VERSION-${asset#trusttunnel-v$ENDPOINT_VERSION-}"
  ENDPOINT="${ENDPOINT%.tar.gz}/trusttunnel_endpoint"
  [[ -f "$ENDPOINT" ]] || fail "official endpoint asset has an unexpected layout: $asset"
  chmod +x "$ENDPOINT"
}

port_host() { # WSL1 shares the host network stack: even the endpoint listener inside
  # the distro answers on the Windows loopback, so every probe stays on 127.0.0.1.
  printf '127.0.0.1'
}

port_open() { (exec 3<>"/dev/tcp/$(port_host "$1")/$1") 2>/dev/null; }

udp_closed() {
  if [[ "$OS_NAME" == windows ]]; then
    # WSL1 shares the host network stack: the endpoint's UDP listener is a host socket
    # visible to netstat (probed); the distro's own /proc/net/udp stays empty.
    ! netstat -ano -p UDP 2>/dev/null | awk -v p=":$1" '$2 ~ p"$"' | grep -q .
  else
    "$PYTHON" - "$1" <<'PY'
import socket, sys
s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
try:
    s.bind(("127.0.0.1", int(sys.argv[1])))
finally:
    s.close()
PY
  fi
}

require_closed() {
  ! port_open "$1" || fail "$(port_host "$1"):$1/TCP is already in use; refusing to adopt or kill a foreign process"
  if [[ "$1" == 18443 ]]; then
    udp_closed "$1" 2>/dev/null || fail "$(port_host "$1"):$1/UDP is already in use; refusing to adopt or kill a foreign process"
  fi
}

require_all_closed() {
  local port
  for port in 12080 18092 18443 19090; do require_closed "$port"; done
}

wait_port() { # TCP port, attempts (0.25 s each), optional owned PID + privileged flag
  local _
  for _ in $(seq 1 "${2:-120}"); do
    if [[ -n "${3:-}" ]]; then owned_alive "$3" "${4:-}" || return 1; fi
    port_open "$1" && return 0
    sleep 0.25
  done
  return 1
}

wait_closed() {
  local _ rc=0
  for _ in $(seq 1 40); do
    if ! port_open "$1"; then
      rc=0
      if [[ "$1" == 18443 ]]; then udp_closed "$1" 2>/dev/null && rc=0 || rc=1; fi
      [[ "$rc" -eq 0 ]] && return 0
    fi
    sleep 0.25
  done
  return 1
}

windows_pid_alive() {
  local winpid="$1"
  [[ "$winpid" =~ ^[0-9]+$ ]] || return 1
  ps -W 2>/dev/null | awk -v winpid="$winpid" 'NR > 1 && $4 == winpid { found=1 } END { exit !found }'
}

owned_alive() { # PID, privileged flag, optional native Windows PID
  if [[ "$OS_NAME" == windows ]]; then
    kill -0 "$1" 2>/dev/null && return 0
    [[ -n "${3:-}" ]] && windows_pid_alive "$3"
    return
  fi
  if [[ -n "${2:-}" && "$(id -u)" != 0 ]]; then
    sudo -n kill -0 "$1" 2>/dev/null
  else
    kill -0 "$1" 2>/dev/null
  fi
}

stop_owned() { # Exact child PID only; never pkill/taskkill-by-image/adopt by port.
  local pid="${1:-}" label="$2" privileged="${3:-}" winpid="${4:-}" _
  [[ -n "$pid" ]] || return 0
  if [[ "$OS_NAME" == windows ]]; then
    if [[ -z "$winpid" ]]; then
      winpid="$(ps -W -p "$pid" 2>/dev/null | awk 'NR == 2 { print $4 }')"
    fi
    if [[ "$winpid" =~ ^[0-9]+$ ]]; then
      taskkill //PID "$winpid" //T //F >/dev/null 2>&1 || true
    else
      kill "$pid" 2>/dev/null || true
    fi
  elif [[ -n "$privileged" && "$(id -u)" != 0 ]]; then
    sudo -n kill -TERM "$pid" 2>/dev/null || true
  else
    kill -TERM "$pid" 2>/dev/null || true
  fi
  for _ in $(seq 1 50); do
    if ! owned_alive "$pid" "$privileged" "$winpid"; then
      wait "$pid" 2>/dev/null || true
      return 0
    fi
    sleep 0.2
  done
  if [[ "$OS_NAME" != windows ]]; then
    if [[ -n "$privileged" && "$(id -u)" != 0 ]]; then
      sudo -n kill -KILL "$pid" 2>/dev/null || true
    else
      kill -KILL "$pid" 2>/dev/null || true
    fi
  fi
  for _ in $(seq 1 20); do
    if ! owned_alive "$pid" "$privileged" "$winpid"; then
      wait "$pid" 2>/dev/null || true
      return 0
    fi
    sleep 0.2
  done
  fail "owned $label process did not stop"
}

assert_alive() {
  [[ -n "$ENDPOINT_PID" ]] && owned_alive "$ENDPOINT_PID" "" || fail "owned endpoint exited unexpectedly"
  [[ -n "$CLIENT_PID" ]] && owned_alive "$CLIENT_PID" "" || fail "owned TrustTunnel client exited unexpectedly"
  [[ -n "$SB_PID" ]] && owned_alive "$SB_PID" "$SB_PRIVILEGED" || fail "owned sing-box exited unexpectedly"
}

stop_endpoint() {
  local rc=0
  if [[ "$OS_NAME" == windows && -n "$ENDPOINT_PID" ]]; then
    # In WSL1 the endpoint is a pico process that killing the wsl.exe wrapper does not
    # reliably tear down (unlike the WSL2 guest); the inner bash wrote its Linux PID to
    # endpoint.pid, so kill it inside the distro first, then reap the wrapper.
    local pid; pid="$(tr -d '\r\n' < "$EP_WORK/endpoint.pid" 2>/dev/null || true)"
    if [[ "$pid" =~ ^[0-9]+$ ]]; then
      wsl_bash "kill $pid 2>/dev/null" >/dev/null 2>&1 || true
    fi
  fi
  if [[ -n "$ENDPOINT_PID" ]]; then
    if stop_owned "$ENDPOINT_PID" endpoint ""; then ENDPOINT_PID=""; else rc=1; fi
  fi
  wait_closed 18443 || { echo "::error::endpoint port 18443 remains open" >&2; rc=1; }
  return "$rc"
}

remove_client_private_files() {
  local rc=0 file
  [[ -n "$RUN" ]] || return 0
  for file in "$RUN/trusttunnel-18092.toml" "$RUN/trusttunnel-18092.toml.tmp"; do
    rm -f "$file" 2>/dev/null || rc=1
    [[ ! -e "$file" ]] || { echo "::error::private client file was not removed: ${file##*/}" >&2; rc=1; }
  done
  return "$rc"
}

teardown() {
  local rc=0 port
  if [[ -n "$SB_PID" ]]; then
    if stop_owned "$SB_PID" sing-box "$SB_PRIVILEGED"; then
      SB_PID=""; SB_PRIVILEGED=""
    else
      rc=1
    fi
  fi
  if [[ -n "$CLIENT_PID" ]]; then
    if stop_owned "$CLIENT_PID" TrustTunnel-client ""; then CLIENT_PID=""; else rc=1; fi
  fi
  stop_endpoint || rc=1
  for port in 12080 18092 19090; do
    wait_closed "$port" || { echo "::error::port $port remains open after teardown" >&2; rc=1; }
  done
  remove_client_private_files || rc=1
  return "$rc"
}

final_cleanup() {
  local rc=0 file
  teardown || rc=1
  for file in "${PRIVATE_FILES[@]:-}"; do
    [[ -n "$file" ]] || continue
    rm -f "$file" 2>/dev/null || rc=1
    [[ ! -e "$file" ]] || { echo "::error::private runtime file was not removed" >&2; rc=1; }
  done
  # A failed run loses its logs with the private workspace: keep the owned processes' last lines
  # (loopback addresses and generated test credentials only), otherwise the cause is unrecoverable.
  # Only the sing-box log: client and endpoint debug logs may echo generated test credentials.
  if [[ $rc -ne 0 && -n "$LOG" && -f "$LOG/sing-box.log" ]]; then
    echo "--- sing-box.log (last 40 lines)"
    tail -n 40 "$LOG/sing-box.log"
  fi
  rm -rf "$WORK" 2>/dev/null || rc=1
  [[ ! -e "$WORK" ]] || { echo "::error::private E2E workspace was not removed" >&2; rc=1; }
  return "$rc"
}
trap 'rc=$?; trap - EXIT; set +e; final_cleanup; cleanup_rc=$?; if [[ $rc -eq 0 && $cleanup_rc -ne 0 ]]; then rc=$cleanup_rc; fi; exit $rc' EXIT

prepare_protocol() { # Fresh random credentials and a fresh, pinned-TLS identity per protocol.
  EP_WORK="$SECRETS/endpoint-$PROTO"
  PROFILE="$SECRETS/profile-$PROTO.json"
  mkdir -p "$EP_WORK"
  # A config file works with both OpenSSL and the LibreSSL shipped on macOS;
  # openssl req -addext is not portable across the five runners.
  cat > "$EP_WORK/openssl.cnf" <<'EOF'
[req]
prompt = no
distinguished_name = dn
x509_extensions = extensions
[dn]
CN = endpoint.test
[extensions]
subjectAltName = DNS:endpoint.test
basicConstraints = critical,CA:TRUE
keyUsage = critical,digitalSignature,keyEncipherment,keyCertSign
extendedKeyUsage = serverAuth
EOF
  openssl req -new -x509 -sha256 -newkey rsa:2048 -nodes -days 2 \
    -config "$EP_WORK/openssl.cnf" \
    -keyout "$EP_WORK/key.pem" -out "$EP_WORK/cert.pem" >/dev/null 2>&1 \
    || fail "fresh endpoint TLS generation failed for $PROTO"
  local bind="127.0.0.1" host="127.0.0.1"
  if [[ "$OS_NAME" == windows ]]; then
    # Inside WSL1 the endpoint binds all interfaces of the shared host stack and is
    # reached on 127.0.0.1 (probed: loopback works even from the production client's
    # interface-bound sockets, and QUIC/UDP flows the same way).
    bind="0.0.0.0"
  fi
  "$PYTHON" - "$EP_WORK" "$PROFILE" "$PROTO" "$bind" "$host" <<'PY'
import json, os, pathlib, secrets, sys
endpoint, profile_path, proto = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2]), sys.argv[3]
bind, host = sys.argv[4], sys.argv[5]
username = "hydra-e2e-" + secrets.token_hex(8)
password = secrets.token_urlsafe(36)
cert = (endpoint / "cert.pem").read_text(encoding="utf-8")
q = lambda value: json.dumps(value, ensure_ascii=True)
(endpoint / "credentials.toml").write_text(
    "[[client]]\nusername = " + q(username) + "\npassword = " + q(password) + "\n",
    encoding="utf-8")
protocol = "http2" if proto == "h2" else "quic"
(endpoint / "vpn.toml").write_text(
    f'listen_address = "{bind}:18443"\n'
    'ipv6_available = false\n'
    'allow_private_network_connections = true\n'
    'credentials_file = "credentials.toml"\n'
    f'[listen_protocols.{protocol}]\n', encoding="utf-8")
(endpoint / "hosts.toml").write_text(
    '[[main_hosts]]\nhostname = "endpoint.test"\n'
    'cert_chain_path = "cert.pem"\nprivate_key_path = "key.pem"\n', encoding="utf-8")
profile = {
    "name": "Hydra TrustTunnel hermetic CI",
    "address": host, "port": 18443,
    "transport": "http2" if proto == "h2" else "http3",
    "sni": "endpoint.test", "uuidOrPassword": "",
    "extra": {
        "hostname": "endpoint.test", "username": username, "password": password,
        "certificate": cert, "client_random": "", "client_random_auth_key": "",
        "dns_upstreams": [], "has_ipv6": False, "skip_verification": False,
        "anti_dpi": False,
    },
}
profile_path.write_text(json.dumps(profile, ensure_ascii=False), encoding="utf-8")
for path in [endpoint / "credentials.toml", endpoint / "key.pem", profile_path]:
    os.chmod(path, 0o600)
PY
  PRIVATE_FILES+=("$PROFILE" "$EP_WORK/credentials.toml" "$EP_WORK/key.pem")
}

write_native_generator() {
  GEN_SRC="$WORK/native-generator"
  GEN_INIT="$WORK/native-generator.init.gradle"
  mkdir -p "$GEN_SRC"
  # DesktopConfigTest.e2e configs owns production sidecar/TOML/client.args generation.
  # Its historical Windows constant is not patched and its JSON is never post-edited:
  # this disposable runner calls the SAME production DesktopConfig.build with the host Os.
  cat > "$GEN_SRC/TrustTunnelNativeCi.kt" <<'KOT'
package ru.gidravpn.hydra.desktop

import org.json.JSONObject
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.desktop.core.DesktopConfig
import java.io.File

private fun required(name: String): String =
    System.getProperty(name)?.takeIf { it.isNotBlank() } ?: error("$name is required")

fun main() {
    val json = JSONObject(File(required("hydra.trustTunnelE2EProfile")).readText())
    val client = File(required("hydra.trustTunnelE2EClient"))
    val endpoint = File(required("hydra.trustTunnelE2EEndpoint"))
    val out = File(required("hydra.trustTunnelE2EOutput")).apply { mkdirs() }
    val os = Os.valueOf(required("hydra.trustTunnelE2EOS").uppercase())
    val profile = ServerProfile(
        name = json.optString("name", "TrustTunnel E2E"),
        protocolId = Protocol.TRUSTTUNNEL.id,
        address = json.getString("address"), port = json.getInt("port"),
        transport = json.optString("transport", "http2"), sni = json.optString("sni"),
        uuidOrPassword = json.optString("uuidOrPassword"),
        extra = json.optJSONObject("extra")?.toString() ?: json.optString("extra", "{}"),
    )
    for (mode in ConnectionMode.entries) {
        val cfg = DesktopConfig.build(
            profile, DesktopSettings(mode = mode, proxyPort = 12080), os,
            DesktopConfig.Api(19090, "secret"), null,
            bridge = DesktopConfig.XrayBridge(18092, null),
            // The local endpoint also egresses in TUN; excluding it prevents an endpoint -> TUN loop.
            bypassPaths = listOf(client.absolutePath, endpoint.absolutePath).distinct(),
            trustTunnelAvailable = true,
        )
        File(out, "sing-box-${mode.name.lowercase()}.json").writeText(cfg.toString(2))
    }
}
KOT
  cat > "$GEN_INIT" <<'GRADLE'
def nativeSource = System.getenv("HYDRA_TT_NATIVE_SOURCE")
if (!nativeSource) throw new GradleException("HYDRA_TT_NATIVE_SOURCE is required")
gradle.projectsEvaluated {
    def desktop = gradle.rootProject.findProject(":desktop")
    if (desktop == null) throw new GradleException(":desktop is missing")
    def testSet = desktop.extensions.getByName("sourceSets").getByName("test")
    desktop.extensions.getByName("kotlin").sourceSets.getByName("test").kotlin.srcDir(nativeSource)
    def testTask = desktop.tasks.named("test")
    testTask.configure {
        filter { includeTestsMatching "ru.gidravpn.hydra.desktop.DesktopConfigTest.e2e configs" }
        outputs.upToDateWhen { false }
        // JAVA_TOOL_OPTIONS carries a new output directory for every attempt; never restore
        // the first sidecar generation from the build cache.
        outputs.cacheIf { false }
    }
    desktop.tasks.register("trustTunnelNativeCiConfig", JavaExec) {
        dependsOn(testTask)
        classpath = testSet.runtimeClasspath
        mainClass.set("ru.gidravpn.hydra.desktop.TrustTunnelNativeCiKt")
    }
}
GRADLE
}

validate_generated() {
  "$PYTHON" - "$RUN" "$PROTO" "$MODE" "$EP_WORK/cert.pem" "$PROFILE" "$CLIENT" "$ENDPOINT" "$OS_NAME" <<'PY'
import json, os, pathlib, sys, tomllib
run, proto, mode, cert_path, profile_path, client, endpoint, os_name = sys.argv[1:]
run = pathlib.Path(run)
profile = json.loads(pathlib.Path(profile_path).read_text(encoding="utf-8"))
args = (run / "client.args").read_text(encoding="utf-8").splitlines()
assert len(args) == 2 and args[0] == "--config" and pathlib.Path(args[1]).name == "trusttunnel-18092.toml"
toml_path = pathlib.Path(args[1])
cfg = tomllib.loads(toml_path.read_text(encoding="utf-8"))
expected_proto = "http2" if proto == "h2" else "http3"
assert cfg["killswitch_enabled"] is True and cfg["vpn_mode"] == "general"
assert "tun" not in cfg.get("listener", {})
assert cfg["listener"]["socks"]["address"] == "127.0.0.1:18092"
e = cfg["endpoint"]
assert e["upstream_protocol"] == expected_proto and e["skip_verification"] is False
assert e["username"] == profile["extra"]["username"] and e["password"] == profile["extra"]["password"]
assert e["certificate"] == pathlib.Path(cert_path).read_text(encoding="utf-8")
config = json.loads((run / f"sing-box-{mode}.json").read_text(encoding="utf-8"))
inbound = config["inbounds"][0]
assert inbound["type"] == ("mixed" if mode == "proxy" else "tun")
if mode == "proxy":
    assert inbound["listen_port"] == 12080
else:
    expected_name = {"windows": "Hydra", "linux": "hydra0", "macos": None}[os_name]
    assert inbound.get("interface_name") == expected_name
    paths = set()
    for rule in config["route"]["rules"]:
        if rule.get("outbound") == "direct": paths.update(rule.get("process_path", []))
    assert os.path.abspath(client) in paths and os.path.abspath(endpoint) in paths
    if os_name == "windows" and mode == "tun":
        # The E2E-only WSL1 egress loop guard; see apply_windows_tun_loop_guard.
        guard = [r for r in config["route"]["rules"]
                 if r.get("outbound") == "direct" and r.get("invert") and "process_name" in r]
        assert guard and "curl.exe" in guard[0]["process_name"], \
            "WSL1 endpoint egress loop guard rule is missing from route.rules"
outbound = [x for x in config["outbounds"] if x.get("tag") == "proxy"]
assert len(outbound) == 1 and outbound[0]["type"] == "socks"
assert outbound[0]["server"] == "127.0.0.1" and outbound[0]["server_port"] == 18092
PY
}

apply_windows_tun_loop_guard() { # The pinned WSL1 endpoint egresses to the internet
  # through the shared Windows stack, so with the TUN default route its own traffic
  # would re-enter the tunnel and loop forever. On Linux/macOS the production
  # process_path bypass (bypassPaths) breaks this loop; the WSL1 endpoint is a pico
  # process with no Windows process identity (QueryFullProcessImageNameW fails —
  # probed), so process rules cannot whitelist it. This E2E-only rule inverts the
  # match: everything that is not the curl probe goes direct, and only curl still
  # reaches the final proxy outbound. The TUN log-count assertions and the
  # endpoint-loss negative control keep the tunnel fail-closed. validate_generated
  # asserts the rule is present.
  "$PYTHON" - "$RUN/sing-box-$MODE.json" <<'PY'
import json, pathlib, sys
path = pathlib.Path(sys.argv[1])
config = json.loads(path.read_text(encoding="utf-8"))
rules = config.setdefault("route", {}).setdefault("rules", [])
if not any(r.get("invert") and "process_name" in r and r.get("outbound") == "direct" for r in rules):
    rules.insert(0, {"invert": True, "process_name": ["curl", "curl.exe"], "outbound": "direct"})
path.write_text(json.dumps(config, indent=2) + "\n", encoding="utf-8")
PY
}

generate() {
  RUN="$WORK/run-$PROTO-$MODE-$ATTEMPT"
  LOG="$RUN/logs"
  mkdir -p "$LOG"
  local profile client out endpoint native_source
  profile="$(native_path "$PROFILE")"
  client="$(native_path "$CLIENT")"
  out="$(native_path "$RUN")"
  endpoint="$(native_path "$ENDPOINT")"
  native_source="$(native_path "$GEN_SRC")"
  export JAVA_TOOL_OPTIONS="${ORIGINAL_JAVA_TOOL_OPTIONS:+${ORIGINAL_JAVA_TOOL_OPTIONS} }-Dhydra.trustTunnelE2EProfile=$profile -Dhydra.trustTunnelE2EClient=$client -Dhydra.trustTunnelE2EOutput=$out -Dhydra.trustTunnelE2EEndpoint=$endpoint -Dhydra.trustTunnelE2EOS=$OS_NAME"
  if ! (cd "$ROOT" && HYDRA_TT_NATIVE_SOURCE="$native_source" gradle -I "$GEN_INIT" \
      :desktop:trustTunnelNativeCiConfig --no-daemon --stacktrace > "$LOG/generate.log" 2>&1); then
    fail "production TrustTunnelArgs/DesktopConfigTest.e2e configs/native DesktopConfig generation failed"
  fi
  [[ -f "$RUN/client.args" && -f "$RUN/trusttunnel-18092.toml" && -f "$RUN/sing-box-$MODE.json" ]] \
    || fail "production config generation did not create all required files"
  PRIVATE_FILES+=("$RUN/trusttunnel-18092.toml" "$RUN/trusttunnel-18092.toml.tmp")
  if [[ "$OS_NAME" == windows && "$MODE" == tun ]]; then
    apply_windows_tun_loop_guard || fail "WSL1 TUN egress loop guard failed"
  fi
  validate_generated || fail "generated production config validation failed"
  "$SB" check -c "$RUN/sing-box-$MODE.json" > "$LOG/sing-box-check.log" 2>&1 \
    || fail "sing-box check rejected the generated native $MODE config"
  echo "    production args/TOML + native DesktopConfig $OS_NAME/$MODE; sing-box check: PASS"
}

wait_log() { # fixed safe log fragment, attempts, owned endpoint must remain alive
  local _
  for _ in $(seq 1 "${2:-40}"); do
    grep -qF "$1" "$3" && return 0
    [[ -z "$ENDPOINT_PID" ]] || owned_alive "$ENDPOINT_PID" "" || return 1
    sleep 0.25
  done
  return 1
}

start_endpoint() {
  if [[ "$OS_NAME" == windows ]]; then
    # The endpoint PID is the wsl.exe wrapper's; it exits with the Linux process, and
    # the inner bash writes its own PID to endpoint.pid for the stop fallback.
    local ep_u work_u
    ep_u="$(wsl_path_u "$ENDPOINT")"
    work_u="$(wsl_path_u "$EP_WORK")"
    wsl.exe -d "$WSL_DISTRO" -e bash -c "cd $work_u && echo \$\$ > endpoint.pid && exec $ep_u -l debug vpn.toml hosts.toml" \
      > "$LOG/endpoint.log" 2>&1 &
    ENDPOINT_PID=$!
  else
    (cd "$EP_WORK" && exec "$ENDPOINT" -l debug vpn.toml hosts.toml) > "$LOG/endpoint.log" 2>&1 &
    ENDPOINT_PID=$!
  fi
  if [[ "$PROTO" == h2 ]]; then
    wait_port 18443 160 "$ENDPOINT_PID" || fail "official h2 endpoint did not open 18443/TCP"
    wait_log "Listening to TCP " 40 "$LOG/endpoint.log" || fail "h2 endpoint did not report its TCP listener"
  else
    wait_log "Listening to UDP " 160 "$LOG/endpoint.log" || fail "official h3 endpoint did not open 18443/UDP"
  fi
}

wait_client_tunnel() { # The sidecar opens its SOCKS listener before its endpoint tunnel
  # exists (probed: the listener log beats the connection log by ~80 ms, and the first
  # connect attempt can fail non-fatally and recover), so wait for the client's own
  # confirmation before sing-box starts routing real traffic through it.
  local _
  for _ in $(seq 1 40); do
    grep -qF 'Successfully connected to endpoint' "$LOG/client.log" && return 0
    owned_alive "$CLIENT_PID" "" || return 1
    sleep 0.25
  done
  return 1
}

start_stack() {
  generate
  # Check after the potentially long Gradle generation, immediately before starting owned listeners.
  require_all_closed
  start_endpoint
  local args=() arg
  while IFS= read -r arg || [[ -n "$arg" ]]; do args+=("${arg%$'\r'}"); done < "$RUN/client.args"
  "$CLIENT" "${args[@]}" > "$LOG/client.log" 2>&1 &
  CLIENT_PID=$!
  wait_port 18092 240 "$CLIENT_PID" || fail "production TrustTunnel sidecar did not open SOCKS 18092"
  wait_client_tunnel || fail "TrustTunnel sidecar did not establish its endpoint tunnel"
  # Production order: sidecar and loopback SOCKS first, sing-box bridge second.
  if [[ "$MODE" == tun && "$OS_NAME" != windows && "$(id -u)" != 0 ]]; then
    sudo -n "$SB" run -c "$RUN/sing-box-$MODE.json" -D "$RUN" > "$LOG/sing-box.log" 2>&1 &
    SB_PRIVILEGED=1
  else
    "$SB" run -c "$RUN/sing-box-$MODE.json" -D "$RUN" > "$LOG/sing-box.log" 2>&1 &
    SB_PRIVILEGED=""
  fi
  SB_PID=$!
  if [[ "$MODE" == proxy ]]; then
    wait_port 12080 120 "$SB_PID" "$SB_PRIVILEGED" || fail "sing-box did not open mixed inbound 12080"
  else
    sleep 6
  fi
  assert_alive
  ! grep -qiE 'FATAL|start inbound.*error' "$LOG/sing-box.log" || fail "sing-box failed to start an inbound"
}

probe() { # http|socks|direct; retain only public HTTP status and curl exit code.
  local args=(-s -o /dev/null -w '%{http_code}' --connect-timeout 5 --max-time 20)
  case "$1" in
    http) args+=(--noproxy '' -x http://127.0.0.1:12080) ;;
    socks) args+=(--noproxy '' --socks5-hostname 127.0.0.1:12080) ;;
    direct) args+=(--noproxy '*') ;;
    *) return 2 ;;
  esac
  set +e
  PROBE_CODE="$("$CURL" "${args[@]}" "$URL")"
  PROBE_RC=$?
  set -e
}

probe_until_204() { # Bounded startup/transient-network retry; negative controls never use this.
  local _
  for _ in 1 2 3; do
    probe "$1"
    [[ "$PROBE_RC" -ne 0 || "$PROBE_CODE" != 204 ]] || return 0
    sleep 2
  done
  fail "$2 rc=$PROBE_RC code=$PROBE_CODE after 3 attempts"
}

assert_direct_ok() {
  probe direct
  [[ "$PROBE_RC" -eq 0 && "$PROBE_CODE" == 204 ]] || fail "$1: direct baseline rc=$PROBE_RC code=$PROBE_CODE"
}

log_count() { # log file, fixed fragment
  awk -v needle="$2" 'index($0, needle) { n++ } END { print n+0 }' "$1"
}

assert_transport_proof() {
  grep -q 'Successfully connected to endpoint' "$LOG/client.log" \
    || fail "TrustTunnel client did not confirm its endpoint connection"
  grep -qF 'New tunnel for client' "$LOG/endpoint.log" || fail "official endpoint did not create a tunnel"
  if [[ "$PROTO" == h2 ]]; then
    grep -qF 'New TCP client:' "$LOG/endpoint.log" || fail "h2 did not reach the endpoint over TCP"
    ! grep -qF 'New QUIC connection' "$LOG/endpoint.log" || fail "h2 unexpectedly used QUIC"
  else
    grep -qF 'New QUIC connection' "$LOG/endpoint.log" || fail "h3 did not reach the endpoint over QUIC"
    ! grep -qF 'New TCP client:' "$LOG/endpoint.log" || fail "h3 unexpectedly used TCP"
  fi
  assert_alive
}

positive_proxy() {
  local before
  before="$(log_count "$LOG/sing-box.log" 'outbound/socks[proxy]')"
  probe_until_204 http PROXY/HTTP
  [[ "$(log_count "$LOG/sing-box.log" 'outbound/socks[proxy]')" -gt "$before" ]] \
    || fail "HTTP request did not reach outbound/socks[proxy]"
  assert_transport_proof
  echo "    $PROTO PROXY/HTTP: mixed inbound -> SOCKS -> TrustTunnel -> endpoint: 204"

  before="$(log_count "$LOG/sing-box.log" 'outbound/socks[proxy]')"
  probe_until_204 socks PROXY/SOCKS
  [[ "$(log_count "$LOG/sing-box.log" 'outbound/socks[proxy]')" -gt "$before" ]] \
    || fail "SOCKS request did not reach outbound/socks[proxy]"
  assert_transport_proof
  echo "    $PROTO PROXY/SOCKS5: mixed inbound -> SOCKS -> TrustTunnel -> endpoint: 204"
}

positive_tun() {
  local before_tun before_socks
  before_tun="$(log_count "$LOG/sing-box.log" 'inbound/tun[tun-in]')"
  before_socks="$(log_count "$LOG/sing-box.log" 'outbound/socks[proxy]')"
  probe_until_204 direct "TUN curl without proxy"
  [[ "$(log_count "$LOG/sing-box.log" 'inbound/tun[tun-in]')" -gt "$before_tun" ]] \
    || fail "no new inbound/tun[tun-in] connection"
  [[ "$(log_count "$LOG/sing-box.log" 'outbound/socks[proxy]')" -gt "$before_socks" ]] \
    || fail "no new tun -> outbound/socks[proxy] connection"
  assert_transport_proof
  echo "    $PROTO TUN: curl without proxy -> tun-in -> SOCKS -> TrustTunnel -> endpoint: 204"
}

positive() {
  if [[ "$MODE" == proxy ]]; then positive_proxy; else positive_tun; fi
}

negative_endpoint_loss() {
  stop_endpoint || fail "owned endpoint teardown for negative control failed"
  assert_alive_after_endpoint_loss
  sleep 3
  if [[ "$MODE" == proxy ]]; then
    assert_direct_ok "invalid PROXY negative control"
    probe http
    [[ "$PROBE_RC" -ne 0 && "$PROBE_CODE" != 204 ]] \
      || fail "HTTP returned a working response or used direct fallback after endpoint loss"
    echo "    negative HTTP: endpoint down -> rc=$PROBE_RC code=$PROBE_CODE; no direct fallback"
    probe socks
    [[ "$PROBE_RC" -ne 0 && "$PROBE_CODE" != 204 ]] \
      || fail "SOCKS returned a working response or used direct fallback after endpoint loss"
    echo "    negative SOCKS: endpoint down -> rc=$PROBE_RC code=$PROBE_CODE; no direct fallback"
  else
    # A direct external baseline cannot bypass active TUN; it is proved before start and after teardown.
    probe direct
    [[ "$PROBE_RC" -ne 0 && "$PROBE_CODE" != 204 ]] \
      || fail "TUN returned a working response or used direct fallback after endpoint loss"
    echo "    negative TUN: endpoint down -> rc=$PROBE_RC code=$PROBE_CODE; no direct fallback"
  fi
  [[ -n "$CLIENT_PID" ]] && owned_alive "$CLIENT_PID" "" || fail "TrustTunnel client exited after endpoint loss"
  [[ -n "$SB_PID" ]] && owned_alive "$SB_PID" "$SB_PRIVILEGED" || fail "sing-box exited after endpoint loss"
}

assert_alive_after_endpoint_loss() {
  [[ -n "$CLIENT_PID" ]] && owned_alive "$CLIENT_PID" "" || fail "TrustTunnel client did not survive endpoint loss"
  [[ -n "$SB_PID" ]] && owned_alive "$SB_PID" "$SB_PRIVILEGED" || fail "sing-box did not survive endpoint loss"
}

verify_teardown() {
  teardown || fail "owned process/port/private-file teardown failed"
  assert_direct_ok "network was not restored after teardown"
  echo "    teardown: owned PIDs stopped, TCP/UDP ports closed, private TOML removed, direct network restored"
}

run_combination() {
  echo "=== $TARGET TrustTunnel $PROTO / $MODE"
  assert_direct_ok "pre-start baseline"
  ATTEMPT=1
  start_stack
  positive
  negative_endpoint_loss
  verify_teardown

  ATTEMPT=2
  start_stack
  positive
  verify_teardown
  echo "    restart after teardown: PASS; second teardown: PASS"
}

check_tun_privileges() {
  if [[ "$OS_NAME" == windows ]]; then
    [[ "$(powershell.exe -NoProfile -Command '([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)' | tr -d '\r')" == "True" ]] \
      || fail "TUN BLOCKED: Windows CI process is not elevated; no TUN PASS is claimed"
  elif [[ "$(id -u)" != 0 ]]; then
    command -v sudo >/dev/null 2>&1 || fail "TUN BLOCKED: passwordless sudo is unavailable"
    sudo -n true || fail "TUN BLOCKED: passwordless sudo is unavailable; no TUN PASS is claimed"
  fi
}

if [[ "$OS_NAME" == windows ]]; then
  setup_windows_wsl
fi
acquire_endpoint
if [[ "$OS_NAME" == windows ]]; then
  [[ "$(wsl_bash "exec $(wsl_path_u "$ENDPOINT") -v" 2>/dev/null | tr -d '\r')" == "$ENDPOINT_VERSION" ]] \
    || fail "official endpoint version is not $ENDPOINT_VERSION"
else
  [[ "$("$ENDPOINT" -v 2>/dev/null)" == "$ENDPOINT_VERSION" ]] || fail "official endpoint version is not $ENDPOINT_VERSION"
fi
[[ "$("$CLIENT" --version 2>/dev/null)" == *"1.3.0"* ]] || fail "production TrustTunnel client is not v1.3.0"
"$SB" version | sed -n '1p'
check_tun_privileges
write_native_generator
for PROTO in h2 h3; do
  prepare_protocol
  for MODE in proxy tun; do run_combination; done
done
echo "=== $TARGET: TrustTunnel h2+h3 × PROXY(HTTP+SOCKS)+TUN, endpoint loss, restart and teardown: PASS"
