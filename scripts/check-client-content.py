#!/usr/bin/env python3
"""Check every application archive for server-only map resources and exact file copies."""
from hashlib import sha256
from pathlib import Path
from zipfile import ZipFile

root = Path(__file__).resolve().parents[1]
target = root / 'client/target'
contents = target / 'lib'
clients = list(target.glob('client-[0-9]*.jar'))
files = ['meadow.json', 'meadow-starts.json', 'spawns.json']
forbidden = {sha256((root / 'server/src/main/resources' / name).read_bytes()).digest() for name in files}
sizes = {(root / 'server/src/main/resources' / name).stat().st_size for name in files}
archives = list(contents.rglob('*.jar'))
if len(clients) != 1 or not clients[0].is_file() or not archives:
    raise SystemExit('Expected one game archive and its libraries. Run a clean package build.')
archives.extend(clients)
for archive in archives:
    with ZipFile(archive) as jar:
        for entry in jar.infolist():
            if entry.is_dir():
                continue
            name = Path(entry.filename).name
            if (name in files or name == 'Frontier.class' or
                    sha256(jar.read(entry)).digest() in forbidden):
                raise SystemExit(f'Server content in {archive.name} at {entry.filename}')
for loose in contents.rglob('*'):
    if not loose.is_file() or loose.suffix == '.jar':
        continue
    if loose.name in files or loose.name == 'Frontier.class' or (
            loose.stat().st_size in sizes and sha256(loose.read_bytes()).digest() in forbidden):
        raise SystemExit(f'Server content in {loose.relative_to(contents)}')
print(f'OK: {len(archives)} application archives without the three map resources or Frontier')
