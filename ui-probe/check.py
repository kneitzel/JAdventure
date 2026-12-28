"""Compare controls privately, independently of the JADV-37/83/86/88 game checks."""
from hashlib import sha256
import argparse
import os
from pathlib import Path
import platform
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parent
TARGET = ROOT / "target"
PLATFORMS = {("Darwin", "arm64"): "macos-arm64", ("Linux", "x86_64"): "linux",
             ("Windows", "amd64"): "windows"}


def build():
    """Use only the selected graphics stack and the reviewed control archives."""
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


def run(libs, candidate, manual=False):
    """Start an independent JVM with its own extraction and profile directories."""
    java = Path((TARGET / "jdk").read_text(encoding="UTF-8")) / "bin" / "java"
    cp = os.pathsep.join(map(str, [TARGET / "classes", *libs]))
    with tempfile.TemporaryDirectory() as work:
        args = [java, "--enable-native-access=ALL-UNNAMED", "-Dorg.lwjgl.system.allocator=system",
                "-Duser.home=" + work, "-Djava.io.tmpdir=" + work, "-Dorg.lwjgl.system.SharedLibraryExtractPath=" + work]
        if sys.platform == "darwin":
            args.append("-XstartOnFirstThread")
        command = [*args, "-cp", cp, "org.jadv.ui.InputProbe", candidate]
        if manual:
            subprocess.run([*command, "--manual"], cwd=work, check=True, stdout=subprocess.DEVNULL,
                           stderr=subprocess.DEVNULL)
            return
        result = subprocess.run(command, cwd=work, timeout=30,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors="replace")
        print(result.stdout)
        markers = {f"{candidate} UI_OK", "UI_CLOSED", "FIELDS_OK", "INVENTORY_OK"}
        if os.getenv("GITHUB_ACTIONS") == "true" and os.getenv("JADV_TEST_CLIPBOARD") == "disposable":
            markers.add("SDL_CLIPBOARD_OK")
        lines = result.stdout.splitlines()
        missing = [m for m in markers if not any(line == m or line.startswith(m + " ") for line in lines)]
        if result.returncode or missing:
            sys.exit(f"{candidate} failed or stopped early, exit {result.returncode}, missing {missing}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manual", choices=["Lemur", "Nifty"], help="Use only invented test input")
    manual = parser.parse_args().manual
    libraries = build()
    if manual:
        run(libraries, manual, True)
    else:
        run(libraries, "Lemur")
        run(libraries, "Nifty")
