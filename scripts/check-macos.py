#!/usr/bin/env python3
"""Compare the packaged macOS runtime with the selected Temurin and OpenJFX inputs."""
import argparse
from hashlib import sha256
from pathlib import Path
import re
import subprocess
from tempfile import TemporaryDirectory
from zipfile import ZipFile


def require(ok, message):
    if not ok:
        raise SystemExit(message)


def commands(path):
    return subprocess.check_output(['otool', '-l', path], text=True)


def sections(path, listing):
    # Signing can change the Mach-O envelope. Compare all file-backed sections.
    data = path.read_bytes()
    result = {}
    for entry in listing.split('\nSection\n')[1:]:
        match = re.match(r'\s*sectname (\S+)\s+segname (\S+)\s+addr \S+\s+size (\S+)\s+offset (\d+)', entry)
        require(match, f'Unrecognized section in {path}')
        name, segment, size, offset = match.groups()
        start = int(offset)
        if start:
            end = start + int(size, 0)
            require(end <= len(data) and (segment, name) not in result, f'Invalid section in {path}')
            result[segment, name] = sha256(data[start:end]).hexdigest()
    require(result, f'No file-backed sections in {path}')
    return result


def inspect(path, original):
    listing = commands(path)
    for command in re.split(r'\nLoad command \d+\n', listing):
        kind = re.search(r'^\s*cmd (LC_\w+)', command)
        if not kind or kind[1] == 'LC_ID_DYLIB':
            continue
        if kind[1].endswith('DYLIB') or kind[1] in ('LC_RPATH', 'LC_LOAD_DYLINKER'):
            link = re.search(r'\n\s*(?:name|path) (.+?) \(offset', command)
            require(link and (link[1] in ('@loader_path','@executable_path','@rpath') or link[1].startswith(('@rpath/', '@loader_path/', '@executable_path/',
                                               '/System/Library/', '/usr/lib/'))),
                    f'External load path in {path.name}: {link[1] if link else command}')
    if original is None:
        return 0
    actual = sections(path, listing)
    require(actual == sections(original, commands(original)), 'Changed native code: '+path.name)
    return len(actual)


def verify(app, temp):
    launcher = 'JAdventureEditor'
    fx_modules = Path('editor')/'target/fx-modules'
    jdk = Path(subprocess.check_output(
        ['sh', '-ec', '. .mvn/temurin.sh; printf %s "$JAVA_HOME"'], text=True))
    contents = app/'Contents'
    runtime = contents/'runtime/Contents/Home'
    modules = re.search('MODULES="([^"]+)"', (runtime/'release').read_text())[1].split()
    legal = {p.relative_to(jdk/'legal') for m in modules if not m.startswith('javafx.')
             for p in (jdk/'legal'/m).rglob('*') if p.is_file()}
    actual = {p.relative_to(runtime/'legal') for p in (runtime/'legal').rglob('*') if p.is_file()}
    require(legal == actual and len(legal) > 0, 'Runtime notice set differs from Temurin')
    for name in legal:
        require((runtime/'legal'/name).read_bytes() == (jdk/'legal'/name).read_bytes(),
                f'Runtime notice changed: {name}')
    require((jdk/'NOTICE').read_bytes() == Path('legal/client/Temurin-NOTICE.txt').read_bytes(),
            'Unexpected Temurin notice')
    def extract(home, dest, includes):
        subprocess.run([jdk/'bin/jimage','extract','--dir',dest,'--include',includes,
                        home/'lib/modules'], check=True)
    extract(jdk, temp/'original', 'glob:**jpackageapplauncher,glob:**JavaApp.icns')
    origin = temp/'original/jdk.jpackage/jdk/jpackage/internal/resources'
    require((origin/'JavaApp.icns').read_bytes() == (contents/'Resources'/(launcher + '.icns')).read_bytes(),
            'Unexpected icon')
    count = inspect(contents/'MacOS'/launcher, origin/'jpackageapplauncher')
    paths = sorted(contents.rglob('*.dylib'))
    for path in paths:
        original = (jdk/'lib/libjli.dylib' if path.parent == runtime.parent/'MacOS'
                    else jdk/path.relative_to(runtime))
        count += inspect(path, original)
    extract(runtime, temp/'linked', 'glob:**.dylib,glob:**.metallib')
    linked = temp/'linked/javafx.graphics'
    with ZipFile(next(fx_modules.glob('javafx-graphics-*-mac-aarch64.jar'))) as fx:
        targets = {n for n in fx.namelist() if n.endswith(('.dylib','.metallib'))}
        require(targets == {p.relative_to(linked).as_posix() for p in (temp/'linked').rglob('*')
                            if p.is_file()} and len(targets) == 9, 'Changed OpenJFX native set')
        for n in targets:
            path = linked/n
            require(path.read_bytes() == fx.read(n), 'Changed OpenJFX entry: '+n)
            if n.endswith('.dylib'):
                inspect(path, None)
    print(f'Temurin: {len(legal)} notices, launcher, icon, {len(paths)} libraries, {count} sections')
    print('OpenJFX: 8 libraries and Metal match graphics JAR. No external load paths.')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('app', type=Path, nargs='?')
    args = parser.parse_args()
    with TemporaryDirectory() as work:
        verify(args.app or Path('editor/target/app/JAdventureEditor.app'), Path(work))
