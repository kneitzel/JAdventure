"""JADV-44, JADV-59. Verify the two-window test on a disposable desktop profile."""
from pathlib import Path
import subprocess
import sys
import tempfile

sys.dont_write_bytecode = True
from check import build, jvm, model


def run(libraries):
    """Use only the verified runtime from the single-window probe."""
    with tempfile.TemporaryDirectory() as work:
        Path(work, "strip.glb").write_bytes(model())
        args = jvm(libraries, work)
        result = subprocess.run([*args, "org.jadv.probe.WindowProbe"], cwd=work, timeout=30,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors="replace")
        print(result.stdout)
        if result.returncode or "WINDOWS_OK" not in result.stdout or "WINDOWS_CLOSED" not in result.stdout:
            sys.exit("Window test failed or incomplete")


if __name__ == "__main__":
    run(build())
