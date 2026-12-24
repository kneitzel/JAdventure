#!/usr/bin/env python3
"""Check every application archive for server-only map resources and exact file copies."""
from hashlib import sha256
from pathlib import Path
from zipfile import ZipFile

root = Path(__file__).resolve().parents[1]
contents = root / 'client/target/app/JAdventure.app/Contents'
files = ['meadow.json', 'meadow-starts.json', 'spawns.json']
forbidden = {sha256((root / 'server/src/main/resources' / name).read_bytes()).digest() for name in files}
archives = list(contents.rglob('*.jar'))
if not archives:
    raise SystemExit('Build the application first')
for archive in archives:
    with ZipFile(archive) as jar:
        for entry in jar.infolist():
            if entry.is_dir():
                continue
            name = Path(entry.filename).name
            if (name in files or name == 'Frontier.class' or
                    sha256(jar.read(entry)).digest() in forbidden):
                raise SystemExit(f'Server content in {archive.name} at {entry.filename}')
for name in files:
    if list(contents.rglob(name)):
        raise SystemExit(f'Server resource present: {name}')
print(f'OK: {len(archives)} application archives without the three map resources or Frontier')
