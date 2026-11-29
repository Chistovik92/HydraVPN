#!/usr/bin/env bash
# Live Hydra Desktop TrustTunnel E2E:
# production TrustTunnelArgs/TOML -> DesktopConfig SOCKS bridge -> native sidecar -> sing-box.
# Git Bash on Windows: bash scripts/desktop-trusttunnel-e2e.sh [proxy|tun|all] [h2|h3|both]
# Credentials and PEM are read only from ignored desktop/build/trusttunnel-e2e files and are never printed.
set -euo pipefail

MODE="${1:-all}"
PROTO="${2:-both}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BASE="$ROOT/desktop/build/trusttunnel-e2e"
CLIENT="$BASE/windows/trusttunnel_client.exe"
SB="$ROOT/desktop/build/classic/windows-x64/Hydra/resources/sing-box.exe"
WSL_DISTRO="${WSL_DISTRO:-Ubuntu}"
URL="https://www.gstatic.com/generate_204"
RUN=""; LOG=""; SB_PID=""; CLIENT_PID=""; ENDPOINT_WIN_PID=""; ENDPOINT_PID_FILE=""
PROBE_CODE=""; PROBE_RC=0
ORIGINAL_JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-}"

fail() {
  echo "::error::$*" >&2
  [[ -z "$LOG" ]] || echo "    logs: $LOG (secret values are not printed)" >&2
  return 1
}

windows_pid_alive() {
  local winpid="$1"
  [[ "$winpid" =~ ^[0-9]+$ ]] || return 1
  ps -W 2>/dev/null | awk -v winpid="$winpid" 'NR > 1 && $4 == winpid { found=1 } END { exit !found }'
}

owned_alive() {
  kill -0 "$1" 2>/dev/null && return 0
  [[ -n "$2" ]] && windows_pid_alive "$2"
}

stop_owned() {
  local pid="${1:-}" winpid=""
  [[ -n "$pid" ]] || return 0
  # Git Bash $! is an MSYS PID. taskkill needs the WINPID column; using the MSYS PID can kill an unrelated process.
  winpid="$(ps -W -p "$pid" 2>/dev/null | awk 'NR == 2 { print $4 }')"
  if [[ "$winpid" =~ ^[0-9]+$ ]]; then
    taskkill //PID "$winpid" //T //F >/dev/null 2>&1 || true
  else
    kill "$pid" 2>/dev/null || true
  fi
  # kill -0 can report the MSYS job dead shortly before the native WINPID actually exits.
  for _ in $(seq 1 50); do
    if ! owned_alive "$pid" "$winpid"; then
      wait "$pid" 2>/dev/null || true
      return 0
    fi
    sleep 0.2
  done
  return 1
}

port_open() { (exec 3<>"/dev/tcp/127.0.0.1/$1") 2>/dev/null; }

require_closed() {
  ! port_open "$1" || fail "127.0.0.1:$1 is already in use; refusing to adopt or kill a foreign process"
}

wait_port() { # $1=port, $2=attempts (0.5 s each)
  for _ in $(seq 1 "${2:-120}"); do
    port_open "$1" && return 0
    sleep 0.5
  done
  return 1
}

wait_closed() {
  for _ in $(seq 1 40); do
    port_open "$1" || return 0
    sleep 0.25
  done
  return 1
}

stop_endpoint() {
  local cleanup_rc=0
  if [[ -n "$ENDPOINT_PID_FILE" && -f "$ENDPOINT_PID_FILE" ]]; then
    local linux_pid
    linux_pid="$(tr -d '\r\n' < "$ENDPOINT_PID_FILE")"
    [[ "$linux_pid" =~ ^[0-9]+$ ]] && wsl.exe -d "$WSL_DISTRO" -- kill -TERM "$linux_pid" >/dev/null 2>&1 || true
  fi
  stop_owned "$ENDPOINT_WIN_PID" || { fail "owned wsl.exe endpoint process did not stop"; cleanup_rc=1; }
  ENDPOINT_WIN_PID=""
  [[ -z "$ENDPOINT_PID_FILE" ]] || rm -f "$ENDPOINT_PID_FILE" || cleanup_rc=1
  ENDPOINT_PID_FILE=""
  wait_closed 18443 || { fail "endpoint still listens on 127.0.0.1:18443"; cleanup_rc=1; }
  return "$cleanup_rc"
}

teardown() {
  local cleanup_rc=0
  stop_owned "$SB_PID" || { fail "owned sing-box did not stop"; cleanup_rc=1; }
  SB_PID=""
  stop_owned "$CLIENT_PID" || { fail "owned TrustTunnel client did not stop"; cleanup_rc=1; }
  CLIENT_PID=""
  stop_endpoint || cleanup_rc=1
  wait_closed 12080 || { fail "mixed inbound is still open after teardown"; cleanup_rc=1; }
  wait_closed 18092 || { fail "TrustTunnel SOCKS is still open after teardown"; cleanup_rc=1; }
  wait_closed 19090 || { fail "Clash API is still open after teardown"; cleanup_rc=1; }
  if [[ -n "$RUN" ]]; then
    rm -f "$RUN/trusttunnel-18092.toml" || cleanup_rc=1
    [[ ! -e "$RUN/trusttunnel-18092.toml" ]] || { fail "private TOML was not removed"; cleanup_rc=1; }
  fi
  return "$cleanup_rc"
}
trap 'rc=$?; trap - EXIT; set +e; teardown; cleanup_rc=$?; if [[ $rc -eq 0 && $cleanup_rc -ne 0 ]]; then rc=$cleanup_rc; fi; exit $rc' EXIT

start_endpoint() {
  local wbase wwork wendpoint wpid qwork qendpoint qpid
  wbase="$(wsl.exe -d "$WSL_DISTRO" -- wslpath -a "$(cygpath -m "$BASE")" | tr -d '\r')"
  wwork="$wbase/work"
  wendpoint="$wbase/endpoint/trusttunnel-v1.3.1-linux-x86_64/trusttunnel_endpoint"
  ENDPOINT_PID_FILE="$BASE/work/hydra-e2e-endpoint-${PROTO}-${ATTEMPT}.pid"
  rm -f "$ENDPOINT_PID_FILE"
  wpid="$(wsl.exe -d "$WSL_DISTRO" -- wslpath -a "$(cygpath -m "$ENDPOINT_PID_FILE")" | tr -d '\r')"
  printf -v qwork '%q' "$wwork"
  printf -v qendpoint '%q' "$wendpoint"
  printf -v qpid '%q' "$wpid"
  # The foreground Linux endpoint keeps its owning wsl.exe alive; write the Linux PID before exec.
  wsl.exe -d "$WSL_DISTRO" -- bash -lc "cd $qwork && echo \$\$ > $qpid && exec $qendpoint -l info vpn.toml hosts.toml" \
    > "$LOG/endpoint.log" 2>&1 &
  ENDPOINT_WIN_PID=$!
  wait_port 18443 40 || fail "Linux endpoint v1.3.1 did not open 18443"
}

generate() {
  RUN="$BASE/hydra-$PROTO"
  mkdir -p "$RUN"
  python - "$BASE/work/client-$PROTO.toml" "$BASE/work/hydra-profile-$PROTO.json" <<'PY'
import json, pathlib, sys, tomllib
src, dst = map(pathlib.Path, sys.argv[1:3])
e = tomllib.loads(src.read_text(encoding="utf-8"))["endpoint"]
host, port = e["addresses"][0].rsplit(":", 1)
extra = {
    "hostname": e["hostname"],
    "username": e.get("username", ""),
    "password": e.get("password", ""),
    "certificate": e.get("certificate", ""),
    "client_random": e.get("client_random_prefix", ""),
    "client_random_auth_key": e.get("client_random_auth_key", ""),
    "dns_upstreams": e.get("dns_upstreams", []),
    "has_ipv6": e.get("has_ipv6", True),
    "skip_verification": e.get("skip_verification", False),
    "anti_dpi": e.get("anti_dpi", False),
}
if e.get("tls_profile"):
    extra["tls_profile"] = e["tls_profile"]
profile = {
    "name": "Hydra TrustTunnel E2E",
    "address": host.strip("[]"),
    "port": int(port),
    "transport": e.get("upstream_protocol", "http2"),
    "sni": e.get("custom_sni") or e["hostname"],
    "uuidOrPassword": "",
    "extra": extra,
}
dst.write_text(json.dumps(profile, ensure_ascii=False), encoding="utf-8")
PY
  local profile client out
  profile="$(cygpath -w "$BASE/work/hydra-profile-$PROTO.json")"
  client="$(cygpath -w "$CLIENT")"
  out="$(cygpath -w "$RUN")"
  export JAVA_TOOL_OPTIONS="${ORIGINAL_JAVA_TOOL_OPTIONS:+${ORIGINAL_JAVA_TOOL_OPTIONS} }-Dhydra.trustTunnelE2EProfile=$profile -Dhydra.trustTunnelE2EClient=$client -Dhydra.trustTunnelE2EOutput=$out"
  export JAVA_HOME="${JAVA_HOME:-C:/Users/Chist/.jdks/jdk-17.0.20+8}"
  if ! (cd "$ROOT" && ./gradlew :desktop:test --no-daemon --rerun \
      --tests 'ru.gidravpn.hydra.desktop.DesktopConfigTest.e2e configs' > "$LOG/generate.log" 2>&1); then
    fail "production config generation failed; see generate.log"
  fi
  "$SB" check -c "$RUN/sing-box-$MODE.json" > "$LOG/sing-box-check.log" 2>&1 \
    || fail "sing-box check rejected the generated $MODE config"
  echo "    production TOML/client args + DesktopConfig $MODE: generated; sing-box check: PASS"
}

start_stack() {
  require_closed 12080
  require_closed 18092
  require_closed 18443
  require_closed 19090
  generate
  start_endpoint
  local args=()
  mapfile -t args < "$RUN/client.args"
  for i in "${!args[@]}"; do args[$i]="${args[$i]%$'\r'}"; done
  "$CLIENT" "${args[@]}" > "$LOG/client.log" 2>&1 &
  CLIENT_PID=$!
  wait_port 18092 120 || fail "TrustTunnel sidecar did not open SOCKS 18092 within 60 s"
  # Production order: sidecar and its loopback SOCKS first, sing-box bridge second.
  "$SB" run -c "$RUN/sing-box-$MODE.json" -D "$RUN" > "$LOG/sing-box.log" 2>&1 &
  SB_PID=$!
  if [[ "$MODE" == proxy ]]; then
    wait_port 12080 40 || fail "sing-box did not open mixed inbound 12080"
  else
    sleep 6
  fi
  kill -0 "$SB_PID" 2>/dev/null || fail "sing-box exited during startup"
  ! grep -qiE 'FATAL|start inbound.*error' "$LOG/sing-box.log" || fail "sing-box failed to start an inbound"
}

probe() { # http|socks|direct; only status and exit code are retained, never the response body
  local args=(-s -o /dev/null -w '%{http_code}' --max-time 20)
  case "$1" in
    http) args+=(-x http://127.0.0.1:12080) ;;
    socks) args+=(--socks5-hostname 127.0.0.1:12080) ;;
    direct) args+=(--noproxy '*') ;;
  esac
  set +e
  PROBE_CODE="$(curl.exe "${args[@]}" "$URL")"
  PROBE_RC=$?
  set -e
}

probe_until_204() { # Bounded startup/transient-network retry; negative controls never use this helper.
  local kind="$1" label="$2"
  for _ in 1 2 3; do
    probe "$kind"
    [[ "$PROBE_RC" -ne 0 || "$PROBE_CODE" != 204 ]] || return 0
    sleep 2
  done
  fail "$label rc=$PROBE_RC code=$PROBE_CODE after 3 attempts"
}

log_count() { # $1=log file, $2=fixed log fragment
  awk -v needle="$2" 'index($0, needle) { n++ } END { print n+0 }' "$1"
}

assert_direct_ok() {
  probe direct
  [[ "$PROBE_RC" -eq 0 && "$PROBE_CODE" == 204 ]] \
    || fail "$1: direct baseline rc=$PROBE_RC code=$PROBE_CODE"
}

positive_proxy() {
  local before
  before="$(log_count "$LOG/sing-box.log" 'outbound/socks[proxy]')"
  probe_until_204 http PROXY/HTTP
  [[ "$(log_count "$LOG/sing-box.log" 'outbound/socks[proxy]')" -gt "$before" ]] \
    || fail "HTTP request did not reach outbound/socks[proxy]"
  echo "    $PROTO PROXY/HTTP via mixed inbound -> SOCKS -> TrustTunnel: 204"

  before="$(log_count "$LOG/sing-box.log" 'outbound/socks[proxy]')"
  probe_until_204 socks PROXY/SOCKS
  [[ "$(log_count "$LOG/sing-box.log" 'outbound/socks[proxy]')" -gt "$before" ]] \
    || fail "SOCKS request did not reach outbound/socks[proxy]"
  echo "    $PROTO PROXY/SOCKS5 via mixed inbound -> SOCKS -> TrustTunnel: 204"
  grep -q 'Successfully connected to endpoint' "$LOG/client.log" \
    || fail "TrustTunnel client did not confirm its endpoint connection"
  kill -0 "$CLIENT_PID" 2>/dev/null || fail "TrustTunnel sidecar exited during PROXY checks"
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
  grep -q 'Successfully connected to endpoint' "$LOG/client.log" \
    || fail "TrustTunnel client did not confirm its endpoint connection"
  kill -0 "$CLIENT_PID" 2>/dev/null || fail "TrustTunnel sidecar exited during TUN checks"
  echo "    $PROTO TUN: curl without proxy -> tun-in -> socks -> TrustTunnel: 204"
}

positive() {
  if [[ "$MODE" == proxy ]]; then positive_proxy; else positive_tun; fi
}

negative_endpoint_loss() {
  stop_endpoint
  sleep 3
  if [[ "$MODE" == proxy ]]; then
    assert_direct_ok "invalid PROXY negative control"
    probe http
    [[ "$PROBE_RC" -ne 0 && "$PROBE_CODE" != 204 ]] \
      || fail "HTTP returned a working response or used direct fallback after endpoint loss"
    echo "    negative HTTP: endpoint down -> rc=$PROBE_RC code=$PROBE_CODE; direct baseline remains 204"
    probe socks
    [[ "$PROBE_RC" -ne 0 && "$PROBE_CODE" != 204 ]] \
      || fail "SOCKS returned a working response or used direct fallback after endpoint loss"
    echo "    negative SOCKS: endpoint down -> rc=$PROBE_RC code=$PROBE_CODE; no direct fallback"
  else
    # A direct baseline cannot succeed while an active TUN is under test; it is checked before start and after teardown.
    probe direct
    [[ "$PROBE_RC" -ne 0 && "$PROBE_CODE" != 204 ]] \
      || fail "TUN returned a working response or used direct fallback after endpoint loss"
    echo "    negative TUN: endpoint down -> rc=$PROBE_RC code=$PROBE_CODE; no direct fallback"
  fi
}

verify_teardown() {
  teardown
  assert_direct_ok "network was not restored after teardown"
  echo "    teardown: owned processes stopped, ports closed, private TOML removed, direct network restored"
}

run_protocol() {
  echo "=== Hydra Desktop TrustTunnel $PROTO / $MODE"
  RUN="$BASE/hydra-$PROTO"
  if [[ "$MODE" == tun ]]; then
    assert_direct_ok "invalid TUN pre-start baseline"
    echo "    TUN pre-start direct baseline: 204"
  fi

  ATTEMPT=1; LOG="$RUN/live-$MODE-1"; mkdir -p "$LOG"
  start_stack
  positive
  negative_endpoint_loss
  verify_teardown

  ATTEMPT=2; LOG="$RUN/live-$MODE-2"; mkdir -p "$LOG"
  start_stack
  positive
  verify_teardown
  echo "    restart after teardown: PASS; second teardown: PASS"
}

run_selected_protocols() {
  if [[ "$REQUESTED_PROTO" == both ]]; then
    PROTO=h2; run_protocol
    PROTO=h3; run_protocol
  else
    PROTO="$REQUESTED_PROTO"; run_protocol
  fi
}

is_admin() {
  [[ "$(powershell.exe -NoProfile -Command '([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)' | tr -d '\r')" == "True" ]]
}

case "$PROTO" in h2|h3|both) ;; *) echo "protocol: h2|h3|both" >&2; exit 2;; esac
case "$MODE" in proxy|tun|all) ;; *) echo "mode: proxy|tun|all" >&2; exit 2;; esac
REQUESTED_PROTO="$PROTO"

[[ -x "$CLIENT" && -x "$SB" \
  && -f "$BASE/endpoint/trusttunnel-v1.3.1-linux-x86_64/trusttunnel_endpoint" \
  && -f "$BASE/work/vpn.toml" && -f "$BASE/work/hosts.toml" ]] || {
  echo "Required ignored local binaries/configs are missing under $BASE or desktop/build/classic/windows-x64" >&2
  exit 2
}

if [[ "$MODE" == proxy || "$MODE" == all ]]; then
  run_selected_protocols
fi
if [[ "$MODE" == tun || "$MODE" == all ]]; then
  if ! is_admin; then
    echo "::warning::TUN BLOCKED: this Windows process is not elevated (Administrator=false); TUN was not started and no PASS is claimed."
    exit 3
  fi
  run_selected_protocols
fi
