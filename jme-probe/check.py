"""Private window and GLB test alongside JADV-18, JADV-19 and JADV-44. No game state."""
from hashlib import sha256
import json
import os
from pathlib import Path
import platform
import struct
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parent
TARGET = ROOT / "target"
PLATFORMS = {("Darwin", "arm64"): "macos-arm64", ("Linux", "x86_64"): "linux",
             ("Windows", "amd64"): "windows"}


def model():
    """Build an original two-joint strip, with equal weights along the middle seam."""
    binary = bytearray()
    views, accessors = [], []

    def data(kind, fmt, rows, **bounds):
        offset = len(binary)
        for row in rows:
            binary.extend(struct.pack("<" + fmt, *row))
        views.append(dict(buffer=0, byteOffset=offset, byteLength=len(binary) - offset))
        accessors.append(dict(bufferView=len(views) - 1, type=kind, count=len(rows),
                              componentType={"f": 5126, "B": 5121, "H": 5123}[fmt[-1]], **bounds))
        return len(accessors) - 1

    attrs = {
        "POSITION": data("VEC3", "3f", [(x, y, 0) for y in (-1, 0, 1) for x in (-0.2, 0.2)],
                         min=[-0.2, -1, 0], max=[0.2, 1, 0]),
        "NORMAL": data("VEC3", "3f", [(0, 0, 1)] * 6),
        "JOINTS_0": data("VEC4", "4B", [(0, 1, 0, 0)] * 6),
        "WEIGHTS_0": data("VEC4", "4f", [(1 - w, w, 0, 0) for w in (0, 0.5, 1) for _ in range(2)]),
    }
    indices = data("SCALAR", "H", [(i,) for i in (0, 1, 2, 2, 1, 3, 2, 3, 4, 4, 3, 5)])
    identity = [int(i % 5 == 0) for i in range(16)]
    inverse = data("MAT4", "16f", [identity, identity])
    times = data("SCALAR", "f", [(0,), (1,), (2,)], min=[0], max=[2])
    shift = data("VEC3", "3f", [(0, 0, 0), (0.9, 0, 0), (0, 0, 0)])
    scene = dict(asset=dict(version="2.0"), scene=0, scenes=[dict(nodes=[0, 1])],
                 nodes=[dict(name="strip", mesh=0, skin=0),
                        dict(name="base", children=[2]), dict(name="tip")],
                 meshes=[dict(primitives=[dict(attributes=attrs, indices=indices)])],
                 skins=[dict(joints=[1, 2], inverseBindMatrices=inverse, skeleton=1)],
                 animations=[dict(name="bend", samplers=[dict(input=times, output=shift, interpolation="LINEAR")],
                                  channels=[dict(sampler=0, target=dict(node=2, path="translation"))])],
                 buffers=[dict(byteLength=len(binary))], bufferViews=views, accessors=accessors)
    text = json.dumps(scene, separators=(",", ":")).encode()
    text += b" " * (-len(text) % 4)
    return (struct.pack("<4sIII4s", b"glTF", 2, len(text) + len(binary) + 28, len(text), b"JSON")
            + text + struct.pack("<I4s", len(binary), b"BIN\0") + binary)


def build():
    """Build outside the game reactor and compare all runtime archives with the reviewed inputs."""
    host = platform.system(), platform.machine().lower()
    if host not in PLATFORMS:
        sys.exit(f"Unreviewed platform {host}")
    classifier = "natives-" + PLATFORMS[host]
    wrapper = ROOT.parent / ("mvnw.cmd" if os.name == "nt" else "mvnw")
    subprocess.run([wrapper, "-B", "-ntp", "-f", ROOT / "pom.xml", f"-Dtarget.native={classifier}",
                    "clean", "package"], check=True, cwd=ROOT.parent)
    expected = {}
    for line in (ROOT / "runtime.sha256").read_text().splitlines():
        digest, name = line.split()
        if "-natives-" not in name or name.endswith(classifier + ".jar"):
            expected[name] = digest
    libs = sorted((TARGET / "lib").iterdir())
    if {p.name: sha256(p.read_bytes()).hexdigest() for p in libs} != expected:
        sys.exit("Unreviewed runtime inputs, check target/lib against runtime.sha256")
    return libs


def jvm(libs, work):
    """Prepare a JVM with native libraries and profiles isolated in the given test directory."""
    work = str(work)
    java = Path((TARGET / "jdk").read_text(encoding="UTF-8")) / "bin" / "java"
    cp = os.pathsep.join(map(str, [TARGET / "classes", *libs]))
    args = [java, "--enable-native-access=ALL-UNNAMED", "-Dorg.lwjgl.system.allocator=system",
            "-Duser.home=" + work, "-Djava.io.tmpdir=" + work, "-Dorg.lwjgl.system.SharedLibraryExtractPath=" + work]
    if sys.platform == "darwin":
        args.append("-XstartOnFirstThread")
    return [*args, "-cp", cp]


def run(libs, payload, expected, marker):
    """Use a fresh JVM, temporary profile and extraction directory per check."""
    with tempfile.TemporaryDirectory() as work:
        Path(work, "strip.glb").write_bytes(payload)
        args = jvm(libs, work)
        if marker == "NATIVE_ERROR":
            # Even a system-wide SDL installation must not mask this negative test.
            args.append("-Dorg.lwjgl.sdl.libname=" + str(Path(work, "absent-SDL3")))
        result = subprocess.run([*args, "org.jadv.probe.RuntimeProbe"], cwd=work, timeout=30,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors="replace")
        print(result.stdout)
        if result.returncode != expected or marker not in result.stdout:
            sys.exit(f"Expected {marker} and exit {expected}, got exit {result.returncode}")
        if marker == "MODEL_ERROR" and "GLB file version = 99" not in result.stdout:
            sys.exit("Unexpected reason for model failure")
        if expected == 0 and "PROBE_CLOSED" not in result.stdout:
            sys.exit("Missing engine shutdown")


if __name__ == "__main__":
    libraries = build()
    strip = model()
    run([jar for jar in libraries if not (jar.name.startswith("lwjgl-sdl-") and "-natives-" in jar.name)],
        strip, 2, "NATIVE_ERROR")
    run(libraries, strip[:4] + struct.pack("<I", 99) + strip[8:], 0, "MODEL_ERROR")
    run(libraries, strip, 0, "PROBE_OK")
