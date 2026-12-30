#!/usr/bin/env python3
"""Reject missing required image files even with a freshly recomputed checksum list."""

from pathlib import Path
from runpy import run_path
from shutil import copytree
import subprocess
import sys
import tempfile


builder = Path(__file__).resolve().parents[1] / 'build-desktop-image'
inventory = run_path(str(builder))['inventory']
original = Path(sys.argv[1])
with tempfile.TemporaryDirectory(prefix='jadventure-image-completeness-') as location:
    work = Path(location)
    image = work / 'Rechecked Desktop Image'
    copytree(original, image)
    protocol, = (image / 'app').glob('protocol-*.jar')
    client, = (image / 'app').glob('client-*.jar')
    missing_cases = {
        client: 'required archive',
        protocol: 'required archive',
        image / 'server/quarkus-run.jar': 'required archive',
        image / 'notices/shared/JAdventure-MIT.txt': 'required notices',
        image / 'notices/client/NOTICE.txt': 'required notices',
        image / 'notices/server/SOURCES.txt': 'required notices',
        image / 'runtime/lib/modules': 'complete bundled runtime',
    }
    without = work / 'removed-input'
    for needed, diagnostic in missing_cases.items():
        needed.rename(without)
        try:
            (image / 'FILES.sha256').write_text(inventory(image, 'FILES.sha256'), encoding='utf-8', newline='\n')
            checked = subprocess.run([sys.executable, builder, '--verify', image], capture_output=True, text=True)
            if checked.returncode != 1 or diagnostic not in checked.stderr:
                raise SystemExit(f'Expected a completeness rejection for {needed.name}: {checked.stderr}')
        finally:
            without.rename(needed)
    (image / 'FILES.sha256').write_text(inventory(image, 'FILES.sha256'), encoding='utf-8', newline='\n')
    subprocess.run([sys.executable, builder, '--verify', image], check=True)
print(f'P268_IMAGE_COMPLETENESS_OK omitted={len(missing_cases)}')
