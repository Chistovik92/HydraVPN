#!/usr/bin/env bash
# Воспроизводимая сборка настоящего TrustTunnelClient v1.3.0 для Linux i686.
# Запускается в Linux x86_64 (на машине Windows — через WSL), ничего не ставит системно.
set -euo pipefail

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WORK="$REPO/desktop/build/trusttunnel-linux-i686"
DOWNLOADS="$WORK/downloads"
TOOLS="$WORK/tools"
SRC="$WORK/src"
ARTIFACTS="$WORK/artifacts"
CLIENT_COMMIT="232f151ea9864849a422666f1ce73ddc1bb4de3a"
CLIENT_VERSION="1.3.0"
NLC_COMMIT="9d05accbe1f22764350fd5dcd6726244be0b2b96"
DNS_COMMIT="58b8c047a651679906cf58c384450e0c5787a628"
ENDPOINT_COMMIT="113cdc89559b9d2698e1477b3d0af89e95c0b7cf"
RUST_VERSION="1.95.0"
RUST_DIST="https://static.rust-lang.org/dist/2026-04-16"
PRESET="musl-cross-i686-relwithdebinfo"
ASSET="trusttunnel_client-v${CLIENT_VERSION}-linux-i686-source.tar.gz"

[[ "$(uname -s)" == Linux && "$(uname -m)" == x86_64 ]] || {
    echo "Ошибка: source build требует Linux x86_64 (на Windows используйте WSL)" >&2
    exit 1
}
for cmd in python3 curl tar unzip sha256sum file readelf strip make git openssl; do
    command -v "$cmd" >/dev/null || { echo "Ошибка: не найден $cmd" >&2; exit 1; }
done
python3 -c 'import sys; assert sys.version_info >= (3, 9), sys.version'
mkdir -p "$DOWNLOADS" "$TOOLS" "$SRC" "$ARTIFACTS"

export LC_ALL=C
export TZ=UTC
export SOURCE_DATE_EPOCH=0
export ZERO_AR_DATE=1
export CARGO_INCREMENTAL=0
export CARGO_NET_GIT_FETCH_WITH_CLI=true
# В WSL .git файл Windows-worktree содержит Windows-путь. Не позволяем сборочным
# подпроцессам случайно подняться до него; все используемые репозитории задаются явно.
export GIT_CEILING_DIRECTORIES="$REPO"
# Суффикс conan2 нужен upstream CMakeLists: при сборке Conan-пакетов он
# отключает вложенный dependency provider и использует уже сгенерированный граф.
export CONAN_HOME="$WORK/conan2"
export CARGO_HOME="$WORK/cargo-home"
export PIP_CACHE_DIR="$WORK/pip-cache"
export ZIG_GLOBAL_CACHE_DIR="$WORK/zig-global-cache"
export TT_CLIENT_VERSION="$CLIENT_VERSION"
NPROC="${NPROC:-4}"

fetch() {
    local url="$1" name="$2" sha="$3"
    local file="$DOWNLOADS/$name"
    if [[ ! -f "$file" ]] || ! printf '%s  %s\n' "$sha" "$file" | sha256sum -c --status; then
        rm -f "$file"
        curl -fL --retry 3 --connect-timeout 20 -o "$file.tmp" "$url"
        printf '%s  %s\n' "$sha" "$file.tmp" | sha256sum -c --status || {
            echo "Ошибка: SHA-256 $name не совпал" >&2
            exit 1
        }
        mv "$file.tmp" "$file"
    fi
    printf '%s  %s\n' "$sha" "$file" | sha256sum -c --status
}

extract_once() {
    local archive="$1" dest="$2" marker="$3" strip="${4:-1}"
    if [[ ! -e "$dest/$marker" ]]; then
        rm -rf "$dest"
        mkdir -p "$dest"
        if [[ "$strip" == 1 ]]; then
            tar -xf "$archive" -C "$dest" --strip-components=1
        else
            tar -xf "$archive" -C "$dest"
        fi
        [[ -e "$dest/$marker" ]] || { echo "Ошибка: в $archive нет $marker" >&2; exit 1; }
    fi
}

# Все скачиваемые архивы и toolchain имеют явно закреплённые SHA-256.
fetch "https://github.com/TrustTunnel/TrustTunnelClient/archive/$CLIENT_COMMIT.tar.gz" \
    "TrustTunnelClient-$CLIENT_COMMIT.tar.gz" "dfaa8c8381db6c6b697a1fecf020a48bdd6c074319d738072e06f8cf8d922d45"
fetch "https://github.com/AdguardTeam/NativeLibsCommon/archive/$NLC_COMMIT.tar.gz" \
    "NativeLibsCommon-$NLC_COMMIT.tar.gz" "840a8bd8c16a120bfc655d86e18b54639cc7a3a71078e7947293e0a3e4049e7d"
fetch "https://github.com/AdguardTeam/DnsLibs/archive/$DNS_COMMIT.tar.gz" \
    "DnsLibs-$DNS_COMMIT.tar.gz" "e09373d4783b93b8cd929b107ab2bf6af39784f364929e3a8449e1fa267d8e75"
fetch "https://github.com/TrustTunnel/TrustTunnel/archive/$ENDPOINT_COMMIT.tar.gz" \
    "TrustTunnel-$ENDPOINT_COMMIT.tar.gz" "75b5fed84ccfbb1ce56aed097ac2a49c5a6ac37fb008f4bb76eb233f8a540376"
fetch "https://github.com/AdguardTeam/NativeLibsCommon/releases/download/v8.2.1/conanfiles.tar.gz" \
    "conanfiles-v8.2.1.tar.gz" "b9b7e4cf1debe129bde00593b44133138a06d0a3b0c9e65010332f28a01bd763"
fetch "https://github.com/Kitware/CMake/releases/download/v3.31.8/cmake-3.31.8-linux-x86_64.tar.gz" \
    "cmake-3.31.8-linux-x86_64.tar.gz" "630615d8e98ac33eba7fbe472626dff5c899c85af3c024585ae109166a6909d0"
fetch "https://github.com/ninja-build/ninja/releases/download/v1.13.1/ninja-linux.zip" \
    "ninja-linux-1.13.1.zip" "0830252db77884957a1a4b87b05a1e2d9b5f658b8367f82999a941884cbe0238"
fetch "https://ziglang.org/download/0.17.0/zig-x86_64-linux-0.17.0.tar.xz" \
    "zig-x86_64-linux-0.17.0.tar.xz" "1cbe9df9f27e6b78d14ccbca43b6703a404ef79ef1c463de901d7f088d4e2026"

extract_once "$DOWNLOADS/cmake-3.31.8-linux-x86_64.tar.gz" "$TOOLS/cmake-3.31.8" bin/cmake
if [[ ! -x "$TOOLS/ninja-1.13.1/ninja" ]]; then
    rm -rf "$TOOLS/ninja-1.13.1"
    mkdir -p "$TOOLS/ninja-1.13.1"
    unzip -q "$DOWNLOADS/ninja-linux-1.13.1.zip" -d "$TOOLS/ninja-1.13.1"
    chmod +x "$TOOLS/ninja-1.13.1/ninja"
fi
extract_once "$DOWNLOADS/zig-x86_64-linux-0.17.0.tar.xz" "$TOOLS/zig-0.17.0" zig

# Standalone Rust components из pinned dist-манифеста: rustup и ~/.rustup не нужны.
RUST_HOME="$TOOLS/rust-$RUST_VERSION"
install_rust_component() {
    local name="$1" target="$2" sha="$3"
    local archive="${name}-${RUST_VERSION}-${target}.tar.xz"
    local dir="$WORK/rust-components/${archive%.tar.xz}"
    fetch "$RUST_DIST/$archive" "$archive" "$sha"
    extract_once "$DOWNLOADS/$archive" "$dir" install.sh
    (cd "$dir" && ./install.sh --prefix="$RUST_HOME" --disable-ldconfig)
}
if [[ ! -x "$RUST_HOME/bin/rustc" ]] || [[ "$("$RUST_HOME/bin/rustc" --version)" != "rustc $RUST_VERSION "* ]]; then
    install_rust_component rustc x86_64-unknown-linux-gnu 8426a3d170a5879f5682f5fbdd024a1779b3951e7baba685af2d6dc32a6dfc15
    install_rust_component cargo x86_64-unknown-linux-gnu e74edd2cf7d0f1f1383b4f00eb90c843750bc489e2ccf7214e6476678a907425
    install_rust_component rust-std x86_64-unknown-linux-gnu 047ea7098803d3500fa1072e9cee5392697e21525559e4458128a2bf874aa382
fi
export PATH="$RUST_HOME/bin:$TOOLS/cmake-3.31.8/bin:$TOOLS/ninja-1.13.1:$TOOLS/zig-0.17.0:$PATH"
if ! find "$RUST_HOME/lib/rustlib/i686-unknown-linux-musl/lib" -name 'libstd-*.rlib' -print -quit 2>/dev/null | grep -q .; then
    install_rust_component rust-std i686-unknown-linux-musl af4d3e7aabb63d39a7a2ff5435cc993b65ff38a2d2e23f1967e519037a1b0455
fi
[[ "$(rustc --version)" == "rustc $RUST_VERSION "* ]]
cmake --version
ninja --version
zig version
cargo --version

CLIENT_SRC="$SRC/client-$CLIENT_COMMIT"
NLC_SRC="$SRC/native-libs-common-$NLC_COMMIT"
DNS_SRC="$SRC/dns-libs-$DNS_COMMIT"
ENDPOINT_SRC="$SRC/endpoint-$ENDPOINT_COMMIT"
extract_once "$DOWNLOADS/TrustTunnelClient-$CLIENT_COMMIT.tar.gz" "$CLIENT_SRC" CMakePresets.json
extract_once "$DOWNLOADS/NativeLibsCommon-$NLC_COMMIT.tar.gz" "$NLC_SRC" conanfile.py
extract_once "$DOWNLOADS/DnsLibs-$DNS_COMMIT.tar.gz" "$DNS_SRC" conanfile.py
extract_once "$DOWNLOADS/TrustTunnel-$ENDPOINT_COMMIT.tar.gz" "$ENDPOINT_SRC" Cargo.lock
extract_once "$DOWNLOADS/conanfiles-v8.2.1.tar.gz" "$CLIENT_SRC/conan" settings_user.yml 0
cp "$CLIENT_SRC/conan/conan_provider.cmake" "$CLIENT_SRC/cmake/conan_provider.cmake"

# Добавляем только отсутствующий upstream i686 preset и Rust-ветку. Исходный
# коммит не меняется; эти минимальные патчи применяются к распакованной копии.
python3 - "$CLIENT_SRC" "$NLC_SRC" "$DNS_SRC" <<'PY'
from pathlib import Path
import sys

client, nlc, dns = map(Path, sys.argv[1:])

def replace_once(path, old, new):
    text = path.read_text(encoding="utf-8")
    if new in text:
        return
    if text.count(old) != 1:
        raise SystemExit(f"Unexpected pinned source contents: {path}: {old[:80]!r}")
    path.write_bytes(text.replace(old, new).encode())

presets = client / "CMakePresets.json"
anchor = '''        {
            "name": "musl-cross-x86_64-relwithdebinfo",'''
preset = '''        {
            "name": "musl-cross-i686-relwithdebinfo",
            "displayName": "musl cross i686 (RelWithDebInfo)",
            "inherits": "musl-cross-base",
            "cacheVariables": {
                "CMAKE_BUILD_TYPE": "RelWithDebInfo",
                "CMAKE_C_COMPILER": "zig;cc;-target;x86-linux-musl",
                "CMAKE_CXX_COMPILER": "zig;c++;-target;x86-linux-musl",
                "CMAKE_SYSTEM_PROCESSOR": "i686"
            }
        },
'''
replace_once(presets, anchor, preset + anchor)
provider = client / "cmake/conan_provider.cmake"
replace_once(provider,
             'if (_C_COMPILER_COMMAND MATCHES ".*-musl(eabi)?-.*")',
             'if (_C_COMPILER_COMMAND MATCHES ".*-musl(eabi)?(-.*)?$")')
cmake = client / "trusttunnel/CMakeLists.txt"
old = '''    elseif (TT_C_COMPILER MATCHES "x86_64.*-linux-musl")
        set(MUSL_ARCH "x86_64")'''
new = '''    elseif (TT_C_COMPILER MATCHES "i686.*-linux-musl|x86-linux-musl")
        set(MUSL_ARCH "i686")
''' + old
replace_once(cmake, old, new)
replace_once(cmake, "cargo ${CARGO_CHANNEL} build ${CARGO_EXTRA_ARGS}",
             "cargo ${CARGO_CHANNEL} build --locked ${CARGO_EXTRA_ARGS}")

nlc_recipe = nlc / "conanfile.py"
replace_once(nlc_recipe, "from conan.tools.files import copy", "from conan.tools.files import copy, get")
start = nlc_recipe.read_text(encoding="utf-8").index("    def source(self):")
end = nlc_recipe.read_text(encoding="utf-8").index("    def generate(self):", start)
text = nlc_recipe.read_text(encoding="utf-8")
source = '''    def source(self):
        if os.listdir(self.source_folder):
            return
        get(self,
            url="https://github.com/AdguardTeam/NativeLibsCommon/archive/9d05accbe1f22764350fd5dcd6726244be0b2b96.tar.gz",
            sha256="840a8bd8c16a120bfc655d86e18b54639cc7a3a71078e7947293e0a3e4049e7d",
            strip_root=True)

'''
if '9d05accbe1f22764350fd5dcd6726244be0b2b96.tar.gz' not in text[start:end]:
    nlc_recipe.write_bytes((text[:start] + source + text[end:]).encode())

dns_recipe = dns / "conanfile.py"
replace_once(dns_recipe, "from conan.tools.files import patch, copy, update_conandata",
             "from conan.tools.files import patch, copy, update_conandata, get")
text = dns_recipe.read_text(encoding="utf-8")
start = text.index("    def source(self):")
end = text.index("    def generate(self):", start)
source = '''    def source(self):
        if os.listdir(self.source_folder):
            return
        get(self,
            url="https://github.com/AdguardTeam/DnsLibs/archive/58b8c047a651679906cf58c384450e0c5787a628.tar.gz",
            sha256="e09373d4783b93b8cd929b107ab2bf6af39784f364929e3a8449e1fa267d8e75",
            strip_root=True)

'''
if '58b8c047a651679906cf58c384450e0c5787a628.tar.gz' not in text[start:end]:
    dns_recipe.write_bytes((text[:start] + source + text[end:]).encode())
PY

if [[ ! -x "$WORK/venv/bin/conan" ]] || [[ "$("$WORK/venv/bin/conan" --version)" != "Conan version 2.34.0" ]]; then
    # Entry points содержат абсолютный shebang: после переноса worktree venv нужно пересоздать.
    python3 -m venv --clear "$WORK/venv"
    "$WORK/venv/bin/python" -m pip install --disable-pip-version-check --upgrade "pip==26.2.1"
    "$WORK/venv/bin/python" -m pip install --disable-pip-version-check \
        "certifi==2026.11.20" \
        "charset_normalizer==3.5.3" \
        "colorama==0.4.6" \
        "conan==2.34.0" \
        "distro==1.9.0" \
        "fasteners==0.20" \
        "idna==3.20" \
        "Jinja2==3.1.6" \
        "MarkupSafe==3.0.4" \
        "patch-ng==1.19.1" \
        "PyYAML==6.0.4" \
        "requests==2.34.2" \
        "truststore==0.10.5" \
        "urllib3==2.8.0"
fi
CONAN="$WORK/venv/bin/conan"
export PATH="$WORK/venv/bin:$PATH"
"$CONAN" profile detect --force
for recipe in "$NLC_SRC"/conan/recipes/*/; do
    "$CONAN" export "$recipe" --user adguard --channel oss
done
"$CONAN" export "$NLC_SRC" --user adguard --channel oss --version 8.2.1
"$CONAN" export "$DNS_SRC" --user adguard --channel oss --version 2.11.0-alpha.2

BUILD_DIR="$CLIENT_SRC/cmake-build-$PRESET"
# После прерванного configure CMakeCache.txt может существовать без build.ninja;
# Makefile тогда пропустил бы configure. Такой неполный каталог пересоздаём явно.
if [[ -f "$BUILD_DIR/CMakeCache.txt" && ! -f "$BUILD_DIR/build.ninja" ]]; then
    rm -rf "$BUILD_DIR"
fi
make -C "$CLIENT_SRC" PRESET="$PRESET" SKIP_BOOTSTRAP=1 SKIP_VENV=1 NPROC="$NPROC" all
BINARY="$BUILD_DIR/trusttunnel/trusttunnel_client"
[[ -f "$BINARY" ]] || { echo "Ошибка: $BINARY не собран" >&2; exit 1; }
strip --strip-unneeded "$BINARY"

check_elf() {
    local binary="$1" headers programs
    file "$binary"
    headers="$(readelf -h "$binary")"
    programs="$(readelf -l "$binary")"
    grep -q 'Class:.*ELF32' <<<"$headers"
    grep -q 'Data:.*little endian' <<<"$headers"
    grep -q 'Type:.*EXEC' <<<"$headers"
    grep -q 'Machine:.*Intel 80386' <<<"$headers"
    if grep -q 'INTERP' <<<"$programs"; then
        echo "Ошибка: Linux i686 binary содержит PT_INTERP и не является статическим" >&2
        return 1
    fi
    file "$binary" | grep -q 'statically linked'
}
check_elf "$BINARY"
[[ "$("$BINARY" --version)" == "trusttunnel_client $CLIENT_VERSION" ]]
"$BINARY" --version

# Реальный локальный endpoint и HTTP server: положительный SOCKS5 CONNECT и
# отрицательная проверка потери endpoint без прямого fallback. Убиваем только созданные здесь PID.
# Endpoint собирается для host x86_64 только для smoke. В WSL нет c++; используем
# тот же pinned Zig через локальный wrapper, ничего не устанавливая в систему.
# boring-sys передаёт cmake clang-флаг с Rust-тройплом (--target=x86_64-unknown-linux-gnu),
# а Zig 0.17 не принимает vendor-компонент 'unknown' (unable to parse target query:
# UnknownOperatingSystem). Wrapper переводит такие флаги в тройпл Zig (x86_64-linux-gnu,
# как и рабочий -target x86-linux-musl у клиента); остальные аргументы проходят как есть.
# Для bindgen из boring-sys нужен системный libclang с resource-заголовками clang,
# а для финальной линковки — libstdc++-dev дефолтного gcc (на GitHub ubuntu-раннерах
# всё есть из коробки; в чистом WSL: sudo apt-get install libclang-18-dev g++).
HOST_TOOLS="$TOOLS/host-bin"
mkdir -p "$HOST_TOOLS"
cat > "$HOST_TOOLS/c++" <<EOF
#!/usr/bin/env bash
args=()
while [[ \$# -gt 0 ]]; do
    case "\$1" in
        --target=*|-target=*)
            triple="\${1#*=}"
            if [[ -n "\$triple" ]]; then
                args+=(-target "\${triple/-unknown-/-}")
            fi
            ;;
        --target|-target)
            if [[ \$# -ge 2 ]]; then
                args+=(-target "\${2/-unknown-/-}")
                shift
            fi
            ;;
        *)
            args+=("\$1")
            ;;
    esac
    shift
done
exec "$TOOLS/zig-0.17.0/zig" c++ "\${args[@]}"
EOF
chmod +x "$HOST_TOOLS/c++"
PATH="$HOST_TOOLS:$PATH" cargo build --locked --release --manifest-path "$ENDPOINT_SRC/Cargo.toml" --bin trusttunnel_endpoint
ENDPOINT_BIN="${CARGO_TARGET_DIR:-$ENDPOINT_SRC/target}/release/trusttunnel_endpoint"
SMOKE="$WORK/smoke"
rm -rf "$SMOKE"
mkdir -p "$SMOKE/http"
printf 'trusttunnel-i686-socks-ok\n' > "$SMOKE/http/payload.txt"
mapfile -t PORTS < <(python3 - <<'PY'
import socket
for _ in range(3):
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        print(sock.getsockname()[1])
PY
)
ENDPOINT_PORT="${PORTS[0]}"
SOCKS_PORT="${PORTS[1]}"
HTTP_PORT="${PORTS[2]}"
# Цель smoke-запросов обязана быть НЕ-loopback: upstream routing (core/src/tunnel.cpp,
# "Routing loopback connection directly") отправляет SOCKS-соединения с loopback
# destination напрямую, в обход туннеля и killswitch (CI 0.8.5-b: позитив шёл мимо
# туннеля, а негативный контроль после остановки endpoint ложно проходил).
SMOKE_HOST="$(python3 - <<'PY'
import socket
with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
    sock.connect(("8.8.8.8", 80))
    print(sock.getsockname()[0])
PY
)"
[[ -n "$SMOKE_HOST" ]] || { echo "Ошибка: не найден исходящий IPv4 для smoke-теста" >&2; exit 1; }

openssl req -new -x509 -sha256 -newkey rsa:2048 -nodes -days 2 \
    -keyout "$SMOKE/key.pem" -out "$SMOKE/cert.pem" -subj "/CN=endpoint.test" \
    -addext "subjectAltName=DNS:endpoint.test" >/dev/null 2>&1
cat > "$SMOKE/vpn.conf" <<EOF
listen_address = "127.0.0.1:$ENDPOINT_PORT"
allow_private_network_connections = true
credentials_file = "credentials.conf"
rules_file = "rules.conf"
[listen_protocols.http2]
EOF
cat > "$SMOKE/tls_hosts.conf" <<'EOF'
[[main_hosts]]
hostname = "endpoint.test"
cert_chain_path = "cert.pem"
private_key_path = "key.pem"
EOF
cat > "$SMOKE/rules.conf" <<'EOF'
[[rule]]
client_random_prefix = "160200085c112870/9622006c5f112b73"
action = "allow"
[[rule]]
action = "deny"
EOF
cat > "$SMOKE/credentials.conf" <<'EOF'
[[client]]
username = "premium"
password = "premium"
EOF
cat > "$SMOKE/client.conf" <<EOF
loglevel = "debug"
vpn_mode = "general"
killswitch_enabled = true
[endpoint]
hostname = "endpoint.test"
addresses = ["127.0.0.1:$ENDPOINT_PORT"]
username = "premium"
password = "premium"
skip_verification = true
upstream_protocol = "http2"
client_random = "160200085c112870/9622006c5f112b73"
[listener.socks]
address = "127.0.0.1:$SOCKS_PORT"
EOF

HTTP_PID=""
ENDPOINT_PID=""
CLIENT_PID=""
assert_smoke_processes_alive() {
    local stage="$1"
    if ! kill -0 "$HTTP_PID" 2>/dev/null || ! kill -0 "$ENDPOINT_PID" 2>/dev/null \
        || ! kill -0 "$CLIENT_PID" 2>/dev/null; then
        echo "Ошибка: HTTP server, endpoint или client завершился во время $stage" >&2
        tail -80 "$SMOKE/http.log" "$SMOKE/endpoint.log" "$SMOKE/client.log" >&2 || true
        exit 1
    fi
}
assert_client_and_http_alive() {
    local stage="$1"
    if ! kill -0 "$HTTP_PID" 2>/dev/null || ! kill -0 "$CLIENT_PID" 2>/dev/null; then
        echo "Ошибка: HTTP server или client завершился во время $stage" >&2
        tail -80 "$SMOKE/http.log" "$SMOKE/client.log" >&2 || true
        exit 1
    fi
}
cleanup() {
    local pid
    for pid in "$CLIENT_PID" "$ENDPOINT_PID" "$HTTP_PID"; do
        if [[ -n "$pid" ]] && kill -0 "$pid" 2>/dev/null; then
            kill "$pid" 2>/dev/null || true
            wait "$pid" 2>/dev/null || true
        fi
    done
}
trap cleanup EXIT
python3 -m http.server "$HTTP_PORT" --bind "$SMOKE_HOST" --directory "$SMOKE/http" > "$SMOKE/http.log" 2>&1 &
HTTP_PID=$!
(cd "$SMOKE" && exec "$ENDPOINT_BIN" -l debug vpn.conf tls_hosts.conf) > "$SMOKE/endpoint.log" 2>&1 &
ENDPOINT_PID=$!
"$BINARY" --config "$SMOKE/client.conf" > "$SMOKE/client.log" 2>&1 &
CLIENT_PID=$!
URL="http://$SMOKE_HOST:$HTTP_PORT/payload.txt"
PASSED=""
for _ in $(seq 1 30); do
    assert_smoke_processes_alive "SOCKS positive"
    if RESPONSE="$(curl -fsS --connect-timeout 2 --max-time 5 --noproxy "" \
        --proxy "socks5h://127.0.0.1:$SOCKS_PORT" "$URL" 2>/dev/null)" \
        && [[ "$RESPONSE" == "trusttunnel-i686-socks-ok" ]]; then
        PASSED=1
        break
    fi
    sleep 1
done
[[ -n "$PASSED" ]] || { tail -80 "$SMOKE/http.log" "$SMOKE/endpoint.log" "$SMOKE/client.log" >&2 || true; exit 1; }
assert_smoke_processes_alive "SOCKS positive"
echo "SOCKS positive: OK"

DIRECT_RESPONSE="$(curl -fsS --connect-timeout 2 --max-time 5 --noproxy '*' "$URL")"
[[ "$DIRECT_RESPONSE" == "trusttunnel-i686-socks-ok" ]] || {
    echo "Ошибка: direct baseline вернул неожиданный ответ" >&2
    exit 1
}
assert_smoke_processes_alive "direct baseline"
echo "Direct baseline: OK"

# Останавливаем только принадлежащий этому запуску endpoint; client и HTTP server живут.
kill "$ENDPOINT_PID"
wait "$ENDPOINT_PID" 2>/dev/null || true
ENDPOINT_PID=""
# Клиенту нужно время, чтобы заметить потерю endpoint и включить killswitch до
# негативной проверки ниже (CI 0.8.5-a: SOCKS-негатив проходил из-за гонки).
sleep 3
assert_client_and_http_alive "endpoint-loss negative"
DIRECT_RESPONSE="$(curl -fsS --connect-timeout 2 --max-time 5 --noproxy '*' "$URL")"
[[ "$DIRECT_RESPONSE" == "trusttunnel-i686-socks-ok" ]] || {
    echo "Ошибка: direct baseline после остановки endpoint вернул неожиданный ответ" >&2
    exit 1
}
assert_client_and_http_alive "endpoint-loss direct baseline"
echo "Direct baseline after endpoint loss: OK"
if curl -fsS --connect-timeout 2 --max-time 5 --noproxy "" \
    --proxy "socks5h://127.0.0.1:$SOCKS_PORT" "$URL" >/dev/null 2>&1; then
    echo "Ошибка: SOCKS negative после остановки endpoint неожиданно прошёл" >&2
    exit 1
fi
assert_client_and_http_alive "SOCKS negative"
echo "SOCKS negative (endpoint loss, no direct fallback): OK"
cleanup
trap - EXIT

mkdir -p "$ARTIFACTS"
cp "$BINARY" "$ARTIFACTS/trusttunnel_client"
cp "$CLIENT_SRC/LICENSE" "$ARTIFACTS/LICENSE-trusttunnel"
STAGE="$WORK/package"
rm -rf "$STAGE"
mkdir -p "$STAGE"
cp "$ARTIFACTS/trusttunnel_client" "$STAGE/trusttunnel_client"
cp "$CLIENT_SRC/LICENSE" "$STAGE/LICENSE"
tar --sort=name --mtime=@0 --owner=0 --group=0 --numeric-owner --format=gnu \
    -C "$STAGE" -cf - trusttunnel_client LICENSE | gzip -n > "$ARTIFACTS/$ASSET.tmp"
mv "$ARTIFACTS/$ASSET.tmp" "$ARTIFACTS/$ASSET"
tar -tzf "$ARTIFACTS/$ASSET"
sha256sum "$ARTIFACTS/$ASSET" | tee "$ARTIFACTS/$ASSET.sha256"
echo "Готово: $ARTIFACTS/$ASSET"
