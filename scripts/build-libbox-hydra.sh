#!/usr/bin/env bash
# Воспроизводимая сборка libbox.aar с экспортом NewNetworkInterfaceIterator и
# NewStringIterator (Hydra Android FFI) из патч-копии sing-ffi v0.1.0-beta.10.
#
# sing-ffi beta.10 использует source-импортёр и не умеет:
#   - связывать типы из внешних sing-box-пакетов по gc-архивам,
#   - строить конструкторы для структур с приватными полями
#     (NetworkInterfaceIterator, StringIterator),
#   - сохранять legacy JNI ID при перестановке функций.
# Патч internal/bind/bind.go добавляет полный export map, Append-конструкторы в конец
# m.functions (ID 448/449, legacy 0..447 без сдвига) и совместимость с source-импортёром.
# Патч internal/native/build.go пробрасывает CgoLDFLAGS в go build.
# Привязки и 4 ABI собираются напрямую через internal/bind.Generate и internal/native.Dist.Compile
# (вместо `go tool sing-ffi build`), затем Kotlin компилируется с -language-version 2.0
# (в приложении Kotlin 2.0.20) и перепаковывается в AAR.
#
# Использование: bash scripts/build-libbox-hydra.sh <каталог-с-исходниками-sing-box>
#                  (или SING_BOX_SRC)
set -euo pipefail
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PATCH="$REPO/scripts/sing-ffi-hydra"
ROOT="${1:-${SING_BOX_SRC:-}}"
[[ -n "$ROOT" && -f "$ROOT/experimental/libbox/platform.go" ]] || {
  echo "ОШИБКА: укажите каталог исходников hiddify-sing-box (первый аргумент или SING_BOX_SRC)" >&2; exit 1; }
ROOT="$(cd "$ROOT" && pwd)"
SING_BOX_VERSION="$(sed -n 's/^val singBoxVersion = "\([^"]*\)".*/\1/p' "$REPO/desktop/build.gradle.kts" | head -1)"
[[ -n "$SING_BOX_VERSION" ]] || { echo "ОШИБКА: нет singBoxVersion в desktop/build.gradle.kts" >&2; exit 1; }

NDK="${ANDROID_NDK_HOME:-}"
if [[ -z "$NDK" ]]; then
  SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/AppData/Local/Android/Sdk}}"
  NDK="$(ls -d "$SDK"/ndk/* 2>/dev/null | sort -V | tail -1)"
fi
[[ -d "$NDK" ]] || { echo "ОШИБКА: не найден Android NDK (задайте ANDROID_NDK_HOME)" >&2; exit 1; }
export ANDROID_NDK_HOME="$NDK"

JDK="${JAVA_HOME:-}"
[[ -f "$JDK/bin/java" ]] || JDK="$(find /usr/lib/jvm "$HOME/.jdks" -maxdepth 1 -type d -name 'jdk-17*' 2>/dev/null | head -1 || true)"
[[ -f "$JDK/bin/java" ]] || { echo "ОШИБКА: нужен JDK 17 (JAVA_HOME)" >&2; exit 1; }
export JAVA_HOME="$JDK"
export GOTOOLCHAIN=go1.27.5

WORK="${HYDRA_LIBBOX_WORK:-$REPO/build/libbox-hydra}"
rm -rf "$WORK"
mkdir -p "$WORK"
PATCHED="$WORK/sing-ffi-patched"
GOSRC="$WORK/gosrc"
mkdir -p "$GOSRC"
# sing-ffi-hydra — только diffs к закреплённому sing-ffi v0.1.0-beta.10: берём исходный модуль
# из кэша Go (он уже нужен для `go tool sing-ffi build` в ROOT) и накладываем патчи поверх.
SING_FFI_VERSION="$(python3 - "$ROOT" <<'PY'
import re, sys
p = sys.argv[1] + "/go.mod"
print(next((m.group(1) for l in open(p, encoding="utf-8")
            if (m := re.match(r"\s*github\.com/sagernet/sing-ffi\s+(\S+)", l))), ""))
PY
)"
[[ "$SING_FFI_VERSION" == "v0.1.0-beta.10" ]] || { echo "ОШИБКА: неожиданная версия sing-ffi: $SING_FFI_VERSION" >&2; exit 1; }
# `go tool sing-ffi` ниже загрузит модуль сам, но копия исходников нужна раньше.
(cd "$ROOT" && go mod download github.com/sagernet/sing-ffi)
GOMODCACHE="$(cd "$ROOT" && go env GOMODCACHE)"
if command -v cygpath >/dev/null 2>&1; then GOMODCACHE="$(cygpath -u "$GOMODCACHE")"; fi
SING_FFI_SRC="$GOMODCACHE/github.com/sagernet/sing-ffi@$SING_FFI_VERSION"
[[ -f "$SING_FFI_SRC/go.mod" ]] || { echo "ОШИБКА: нет sing-ffi $SING_FFI_VERSION в кэше Go (запустите go mod download)" >&2; exit 1; }
cp -R "$SING_FFI_SRC/." "$PATCHED/"
chmod -R u+w "$PATCHED"
cp -R "$PATCH/." "$PATCHED/"

# Канонические имена legacy JNI-символов (ID 0..447), зафиксированные до введения
# новых конструкторов. Используются только для проверки, что генерация не сдвинула ID.
LEGACY="$PATCH/jni_legacy.tsv"
[[ "$(wc -l < "$LEGACY" | tr -d ' ')" == "448" ]] || { echo "ОШИБКА: неверный jni_legacy.tsv" >&2; exit 1; }

# sing-ffi v0.1.0-beta.10 не принимает func() в экспортируемых методах и не позволяет
# записывать один и тот же тип одновременно record и object (FindConnectionOwner).
python3 - "$ROOT" <<'PY'
import os, sys
root = sys.argv[1]
dns = os.path.join(root, "experimental", "libbox", "dns.go")
s = open(dns, encoding="utf-8").read()
s = s.replace("""func (c *ExchangeContext) OnCancel(callback func()) {
	go func() {
		<-c.context.Done()
		callback()
	}()
}

""", "")
open(dns, "w", encoding="utf-8", newline="\n").write(s)
for rel in ["experimental/libbox/platform.go", "experimental/libbox/connection_owner_android.go",
            "experimental/libbox/connection_owner_darwin.go"]:
    fp = os.path.join(root, rel)
    s = open(fp, encoding="utf-8").read()
    s = s.replace("(ipProtocol int32, sourceAddress string, sourcePort int32, destinationAddress string, destinationPort int32) (*ConnectionOwner, error)",
                  "(ipProtocol int32, sourceAddress string, sourcePort int32, destinationAddress string, destinationPort int32) (ConnectionOwner, error)")
    open(fp, "w", encoding="utf-8", newline="\n").write(s)
fp = os.path.join(root, "experimental", "libbox", "platform.go")
s = open(fp, encoding="utf-8").read()
if "func NewNetworkInterfaceIterator(" not in s:
    s += """
// Hydra Android FFI: singleton-конструктор для приватных полей entries/index.
func NewNetworkInterfaceIterator(entries []NetworkInterface) *NetworkInterfaceIterator {
	return &NetworkInterfaceIterator{entries: entries}
}
"""
if "func NewStringIterator(" not in s:
    s += """
// Hydra Android FFI: singleton-конструктор для приватных полей entries/index.
func NewStringIterator(entries []string) *StringIterator {
	return &StringIterator{entries: entries}
}
"""
open(fp, "w", encoding="utf-8", newline="\n").write(s)
PY

# 1. Dry-run штатного sing-ffi, чтобы получить job.json (flags, tags, overlay, 4 ABI).
cd "$ROOT"
export GOFLAGS=-mod=mod
export GOTOOLCHAIN=go1.27.5
"go" tool sing-ffi build experimental/libbox/ffi.json \
  --set "VERSION=$SING_BOX_VERSION" \
  --set "OUT=$WORK/out" \
  --platform android-main --dry-run > "$WORK/job.json"

python3 - "$WORK/job.json" <<'PY'
import json, sys
p = sys.argv[1]
j = json.load(open(p, encoding="utf-8"))
# overlay/пути к toolchain в job.json платформо-зависимы; для сборки оставляем как есть.
json.dump(j[0], open(p, "w", encoding="utf-8"), ensure_ascii=False)
PY

# 2. Полный map export-архивов для gcimporter (github.com/sagernet/sing-box/... и зависимости).
NDK_BIN="$(ls -d "$NDK"/toolchains/llvm/prebuilt/*/bin 2>/dev/null | head -1)"
[[ -d "$NDK_BIN" ]] || { echo "ОШИБКА: не найден bin в NDK $NDK" >&2; exit 1; }
PKG="github.com/sagernet/sing-box/experimental/libbox"
PKG_DIR="./experimental/libbox"

python3 - "$WORK" "$ROOT" "$NDK_BIN" "$PKG" "$PKG_DIR" "$JDK" "$PATCH/jni_legacy.tsv" "$REPO" "$SING_BOX_VERSION" <<'PY'
import json, os, pathlib, re, shutil, subprocess, sys, zipfile, urllib.request
WORK, ROOT, NDK_BIN, PKG, PKG_DIR, JDK, PATCH_TSV, REPO, SING_BOX_VERSION = sys.argv[1:10]
WORK, ROOT = pathlib.Path(sys.argv[1]), sys.argv[2]
triples = {
    "arm64": ("arm64-v8a", "aarch64-linux-android"),
    "amd64": ("x86_64", "x86_64-linux-android"),
    "arm": ("armeabi-v7a", "armv7a-linux-androideabi"),
    "386": ("x86", "i686-linux-android"),
}
job = json.loads((pathlib.Path(WORK)/"job.json").read_text(encoding="utf-8"))
builds = {b["target"].split("/")[-1]: b for b in job["builds"]}
env = os.environ.copy()
env["GOFLAGS"] = "-mod=mod"
# `native.Dist.Compile` запускает `go build` с Environ()+Dist.Env; exec.Cmd.Environ()
# возвращает только явно заданные переменные (без os.Environ()). Без GOMODCACHE
# cmd/go/internal/work.BuildInit видит cfg.GOMODCACHE="" и ложно отвергает overlay
# ("Files beneath GOMODCACHE () must not be replaced"). `go env` отдаёт канонический
# путь платформы (на Windows Git Bash — Windows-путь, понятный Go-бинарю).
for key in ("GOMODCACHE", "GOPATH", "GOCACHE"):
    env[key] = subprocess.check_output(["go", "env", key], text=True).strip()

def archive_link_flags(path):
    with open(path, "rb") as f:
        assert f.read(8) == b"!<arch>\n"
        while True:
            hdr = f.read(60)
            if len(hdr) < 60:
                return []
            size = int(hdr[48:58].decode().strip())
            name = hdr[:16].decode().strip()
            data = f.read(size)
            if size % 2:
                f.read(1)
            if name == "_go_.o":
                return [m.group(1).decode() for m in re.finditer(rb'go:cgo_ldflag\s+"([^"]*)"', data)]

def cgo_ldflags_for(arch):
    b = builds[arch]
    abi, triple = triples[arch]
    benv = dict(env)
    benv.update({
        "GOOS": "android", "GOARCH": arch, "CGO_ENABLED": "1",
        "CC": '"' + os.path.join(NDK_BIN, "clang") + '" --target=' + triple + "24",
        "CXX": '"' + os.path.join(NDK_BIN, "clang++") + '" --target=' + triple + "24",
        "CGO_LDFLAGS": "-Wl,-z,max-page-size=16384,-soname,libbox.so,--pack-dyn-relocs=android",
    })
    if arch == "arm":
        benv["GOARM"] = "7"
    ov = pathlib.Path(WORK) / (arch + "-overlay.json")
    ov.write_text(json.dumps({"Replace": b["overlay"]}), encoding="utf-8")
    args = ["go", "list", "-deps", "-export", "-buildmode=c-shared", "-overlay=" + str(ov),
            "-json=Export,Standard,CgoFiles,CXXFiles,SwigFiles,SwigCXXFiles",
            "-tags=" + ",".join(b["tags"]), "-trimpath", "-buildvcs=false", PKG_DIR, "runtime/cgo"]
    q = subprocess.run(args, cwd=ROOT, env=benv, capture_output=True, text=True)
    assert q.returncode == 0, q.stderr[-4000:]
    dec = json.JSONDecoder()
    s = q.stdout
    cgo_flags = []
    while s.strip():
        obj, idx = dec.raw_decode(s.lstrip())
        s = s.lstrip()[idx:]
        if obj.get("Export") and (obj.get("Standard") or obj.get("CgoFiles") or obj.get("SwigFiles") or obj.get("SwigCXXFiles")):
            cgo_flags.extend(archive_link_flags(obj["Export"]))
    return cgo_flags

def dist_for(arch):
    b = builds[arch]
    abi, triple = triples[arch]
    ov = pathlib.Path(WORK) / (arch + "-overlay.json")
    if not ov.exists():
        ov.write_text(json.dumps({"Replace": b["overlay"]}), encoding="utf-8")
    args = ["go", "list", "-deps", "-export", "-buildmode=c-shared", "-overlay=" + str(ov),
            "-json=ImportPath,Export,Match", "-tags=" + ",".join(b["tags"]),
            "-trimpath", "-buildvcs=false", PKG_DIR]
    benv = dict(env, GOOS="android", GOARCH=arch, CGO_ENABLED="1",
                CC='"' + os.path.join(NDK_BIN, "clang") + '" --target=' + triple + "24",
                CXX='"' + os.path.join(NDK_BIN, "clang++") + '" --target=' + triple + "24")
    if arch == "arm":
        benv["GOARM"] = "7"
    q = subprocess.run(args, cwd=ROOT, env=benv, capture_output=True, text=True)
    assert q.returncode == 0, q.stderr[-4000:]
    dec = json.JSONDecoder()
    s = q.stdout
    export = None
    export_map = {}
    while s.strip():
        obj, idx = dec.raw_decode(s.lstrip())
        s = s.lstrip()[idx:]
        if obj.get("Export"):
            export_map[obj["ImportPath"]] = obj["Export"]
            if obj.get("ImportPath") == PKG or PKG in obj.get("Match", []):
                export = obj["Export"]
    assert export, "no export archive for " + PKG
    return dict(abi=abi, export=export, export_map=export_map, cgo_flags=cgo_ldflags_for(arch))

d_arm64 = dist_for("arm64")
(WORK/"export_map.json").write_text(json.dumps(d_arm64["export_map"]), encoding="utf-8")
env_patched = dict(env, GOFLAGS="", GOTOOLCHAIN="go1.27.5")

def build_helper(name):
    q = subprocess.run(["go", "build", "-o", str(pathlib.Path(WORK)/(name+".exe")), "./"+name+"_tmp.go"],
                       cwd=pathlib.Path(WORK)/"sing-ffi-patched", env=env_patched, capture_output=True, text=True)
    assert q.returncode == 0, q.stderr[-4000:]
    return str(pathlib.Path(WORK)/(name+".exe"))

gen = build_helper("gen")
compile = build_helper("compile")
GOSRC = pathlib.Path(WORK)/"gosrc"
q = subprocess.run([gen, str(pathlib.Path(WORK)/"job.json"), PKG, d_arm64["export"],
                    str(GOSRC), str(pathlib.Path(WORK)/"export_map.json")],
                   cwd=ROOT, env=env, capture_output=True, text=True)
assert q.returncode == 0, q.stderr[-4000:]

# Проверка: legacy JNI ID 0..447 не сдвинуты, новые конструкторы получили 448 и 449.
jni = (GOSRC/"libbox_jni.c").read_text(encoding="utf-8")
sf = re.findall(r'case (\d+): result = ffi_Libbox_([A-Za-z0-9_]+)\(data, size\);', jni)
legacy = [l.split("\t", 1) for l in pathlib.Path(PATCH_TSV).read_text(encoding="utf-8").splitlines() if "\t" in l]
assert len(sf) == 449, len(sf)
km = {sym.replace("ffi_Libbox_", ""): int(cid) for cid, sym in legacy}
assert len(km) == 448, len(km)
for cid, sym in sf:
    assert (km.get(sym) == int(cid)) if sym in km else (int(cid) in (448, 449)), (cid, sym)
kt = (GOSRC/"Libbox.kt").read_text(encoding="utf-8")
assert "Native.call(448, _input.bytes())" in kt
assert "Native.call(449, _input.bytes())" in kt
print("JNI bindings verified: 448 legacy IDs + 448/449 new constructors", flush=True)

built_so = {}
for arch, (abi, triple) in triples.items():
    d = d_arm64 if arch == "arm64" else dist_for(arch)
    b = builds[arch]
    ldflags = "-Wl,-z,max-page-size=16384,-soname,libbox.so,--pack-dyn-relocs=android"
    dist = {
        "Target": {"OS": "android", "Arch": arch},
        "Tags": b["tags"],
        "LDFlags": b["ldflags"],
        "Trimpath": True,
        "BuildVCS": False,
        "Overlay": b["overlay"],
        "Env": [
            "GOOS=android", "GOARCH=" + arch, "CGO_ENABLED=1",
            "CC=" + '"' + os.path.join(NDK_BIN, "clang") + '" --target=' + triple + "24",
            "CXX=" + '"' + os.path.join(NDK_BIN, "clang++") + '" --target=' + triple + "24",
            "CGO_LDFLAGS=" + ldflags,
            "GOMAXPROCS=2",
            "GOTOOLCHAIN=go1.27.5",
        ] + [
            # native.Dist.Compile не наследует os.Environ(): exec.Cmd.Env задана явно,
            # поэтому все Go-переменные должны быть здесь. Значения — канонические
            # (`go env`), на Windows Git Bash это Windows-пути, понятные Go-бинарю.
            "GOMODCACHE=" + env["GOMODCACHE"],
            "GOPATH=" + env["GOPATH"],
            "GOCACHE=" + env["GOCACHE"],
        ] + ([
            "TMP=" + os.environ.get("TEMP", ""),
            "TEMP=" + os.environ.get("TEMP", ""),
            "TMPDIR=" + str(WORK),
        ] if os.name == "nt" or os.environ.get("MSYSTEM") else []),
        "CgoLDFLAGS": d["cgo_flags"],
        "ImportPath": PKG,
        "Export": d["export"],
    }
    if arch == "arm":
        dist["Env"].append("GOARM=7")
    so_path = GOSRC / ("libbox_" + arch + ".so")
    q = subprocess.run([compile, str(ROOT), str(pathlib.Path(WORK)/"job.json"), str(GOSRC/"libbox.go"),
                        str(GOSRC/"libbox_jni.c"), json.dumps(dist), str(so_path)],
                       cwd=ROOT, env=env, capture_output=True, text=True)
    print("compile", arch, "rc", q.returncode, q.stdout[-300:], q.stderr[:1200], flush=True)
    assert q.returncode == 0
    built_so[abi] = so_path

# 3. Компиляция Kotlin 2.0 (совместимо с приложением).
# Патч bind.go генерирует пустые строки-заглушки `class ` для object-типов без методов
# и второй `class NetworkInterface internal constructor` (record + object стороны
# одного и того же JNI-типа). kotlinc не принимает ни то, ни другое — убираем так же,
# как это делает рабочая сборка AAR: только эти строки и ровно один дубль.
kt_src = (GOSRC/"Libbox.kt").read_text(encoding="utf-8")
kt_lines = [l for l in kt_src.splitlines() if l != "class " and l != "class data : Any"]
ni_starts = [i for i, l in enumerate(kt_lines) if l.startswith("class NetworkInterface internal constructor(")]
assert len(ni_starts) == 2, ni_starts
ni = ni_starts[1]
assert kt_lines[ni + 3] == "}", kt_lines[ni:ni+4]
del kt_lines[ni:ni+4]
kt_clean = GOSRC/"LibboxClean.kt"
kt_clean.write_text("\n".join(kt_lines) + "\n", encoding="utf-8")

gradle = pathlib.Path(os.environ.get("GRADLE_USER_HOME", os.path.expanduser("~/.gradle"))) / "caches/modules-2/files-2.1"
jar_cache = pathlib.Path(WORK)/"kotlin-jars"
jar_cache.mkdir(parents=True, exist_ok=True)
def find_jar(group, artifact, version):
    hits = sorted((gradle / group / artifact / version).rglob("*.jar"))
    if hits:
        return hits[0]
    # CI: gradle/actions/setup-gradle кэш может не восстановиться (ошибка сервиса кэша),
    # поэтому kotlinc-зависимости скачиваются с Maven Central по закреплённым версиям.
    # Версии не меняются: те же, что резолвит Gradle при прогретом кэше.
    dst = jar_cache / (artifact + "-" + version + ".jar")
    if not dst.exists():
        url = "https://repo1.maven.org/maven2/" + group.replace(".", "/") + "/" + artifact + "/" + version + "/" + dst.name
        print("download", url, flush=True)
        urllib.request.urlretrieve(url, dst)
    assert dst.stat().st_size > 0, dst
    return dst
cp_jars = [find_jar("org.jetbrains.kotlin", "kotlin-stdlib", "2.0.20"),
           find_jar("org.jetbrains.kotlinx", "kotlinx-coroutines-core-jvm", "1.8.1")]
compiler_cp = os.pathsep.join([
    str(find_jar("org.jetbrains.kotlin", "kotlin-compiler-embeddable", "2.0.20")),
    str(find_jar("org.jetbrains.kotlin", "kotlin-daemon-embeddable", "2.0.20")),
    str(find_jar("org.jetbrains.kotlin", "kotlin-script-runtime", "2.0.20")),
    str(find_jar("org.jetbrains.kotlin", "kotlin-reflect", "1.9.23")),
    str(find_jar("org.jetbrains", "annotations", "13.0")),
    str(find_jar("org.jetbrains.intellij.deps", "trove4j", "1.0.20200330")),
    str(cp_jars[0]), str(cp_jars[1]),
])
cls_out = pathlib.Path(WORK)/"classes"
shutil.rmtree(cls_out, ignore_errors=True)
cls_out.mkdir(parents=True, exist_ok=True)
q = subprocess.run([JDK + "/bin/java", "-cp", compiler_cp, "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
                    "-language-version", "2.0", "-api-version", "2.0", "-jvm-target", "17",
                    "-classpath", os.pathsep.join(map(str, cp_jars)), "-d", str(cls_out), str(kt_clean)],
                   capture_output=True, text=True, env=env)
print("kotlinc rc", q.returncode, q.stdout[-1500:], q.stderr[-1500:], flush=True)
assert q.returncode == 0
classes_jar = pathlib.Path(WORK)/"classes.jar"
q = subprocess.run([JDK + "/bin/jar", "cf", str(classes_jar), "-C", str(cls_out), "."], capture_output=True, text=True)
assert q.returncode == 0, q.stderr

# 4. Сборка AAR на базе штатного манифеста из job.json.
aar = pathlib.Path(WORK)/"libbox.aar"
manifest = '<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="io.nekohasekai.libbox">\n    <uses-sdk android:minSdkVersion="24" />\n</manifest>\n'
proguard = '-keep class io.nekohasekai.libbox.Native { *; }\n-keep interface io.nekohasekai.libbox.Completion { *; }\n-keep interface io.nekohasekai.libbox._Callback { *; }\n'
with zipfile.ZipFile(aar, "w", zipfile.ZIP_DEFLATED) as z:
    z.writestr("AndroidManifest.xml", manifest)
    z.writestr("R.txt", "")
    z.write(classes_jar, "classes.jar")
    z.writestr("proguard.txt", proguard)
    for abi, so in built_so.items():
        z.writestr("jni/" + abi + "/", "")
        z.write(so, "jni/" + abi + "/libbox.so")

APP_LIBS = pathlib.Path(REPO)/"app/libs"
APP_LIBS.mkdir(parents=True, exist_ok=True)
shutil.copyfile(aar, APP_LIBS/"libbox.aar")
(APP_LIBS/"libbox.aar.version").write_text(SING_BOX_VERSION + "\n", encoding="utf-8")
(APP_LIBS/"libbox.aar.patch").write_text("UPSTREAM-FIXED\n", encoding="utf-8")
print("==> app/libs/libbox.aar", aar.stat().st_size, SING_BOX_VERSION, flush=True)
PY
