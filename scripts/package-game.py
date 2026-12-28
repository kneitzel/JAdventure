#!/usr/bin/env python3
"""Build and inventory a private, source-free JAdventure game image on its target host."""
import argparse
from collections import Counter
from contextlib import contextmanager, nullcontext
import csv
from datetime import datetime, timezone
import gzip
from hashlib import file_digest
import json
import os
from pathlib import Path
import platform
import re
import runpy
import shutil
import stat
import subprocess
import sys
import tarfile
import tempfile
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

ROOT = Path(__file__).resolve().parents[1]
LEGAL = ROOT / 'legal'
TARGET = ROOT / 'game-image' / 'target'
TEMURIN = 'Temurin-25.0.5.1+2'
JDK_ARCHIVES = {
    'macos-arm64': 'OpenJDK25U-jdk_aarch64_mac_hotspot_25.0.5.1_2.tar.gz',
    'windows-x64': 'OpenJDK25U-jdk_x64_windows_hotspot_25.0.5.1_2.zip',
    'linux-x64': 'OpenJDK25U-jdk_x64_linux_hotspot_25.0.5.1_2.tar.gz',
}
MODULES = ('java.desktop', 'java.instrument', 'java.logging', 'java.management', 'java.management.rmi',
           'java.naming', 'java.net.http', 'java.security.jgss', 'java.sql', 'jdk.charsets', 'jdk.crypto.ec',
           'jdk.management', 'jdk.naming.dns', 'jdk.security.auth', 'jdk.unsupported', 'jdk.zipfs')
REMOVED_TEXTURES = {f'Common/Textures/{name}.png'
                    for name in ('MissingMaterial', 'MissingModel', 'MissingTexture', 'dot', 'lightbulb32')}


def require(condition, message):
    """Stop before publishing an invalid local artifact."""
    if not condition:
        raise ValueError(message)


def checksum(path):
    """Hash the actual bytes without loading whole archives into memory."""
    with path.open('rb') as stream:
        return file_digest(stream, 'sha256').hexdigest()


def host_target(system=None, machine=None):
    """Resolve only the agreed operating system and architecture pairs."""
    system = system or platform.system()
    arch = (machine or platform.machine()).lower()
    if arch == 'amd64':
        arch = 'x86_64'
    target = {('Darwin', 'arm64'): 'macos-arm64', ('Darwin', 'aarch64'): 'macos-arm64',
              ('Windows', 'x86_64'): 'windows-x64', ('Linux', 'x86_64'): 'linux-x64'}.get((system, arch))
    require(target, f'Kein Spielpaket für {system} / {arch}. macOS arm64, Windows x64 oder Linux x64 verwenden.')
    return target


def jdk_release(home):
    """Read exact release metadata from the JVM selected by Maven."""
    return dict(re.findall(r'^([A-Z_]+)="([^"]*)"$', (home/'release').read_text(encoding='utf-8'), re.M))


def checked_jdk(home, target, archive):
    """Require signed macOS inputs or independently matching original Windows/Linux binaries."""
    release = jdk_release(home)
    expected_os = {'macos-arm64': ('Darwin',), 'windows-x64': ('Windows', 'Windows_NT'), 'linux-x64': ('Linux',)}[target]
    require(release.get('IMPLEMENTOR_VERSION') == TEMURIN and release.get('OS_NAME') in expected_os,
            'Die geprüfte Temurin-Laufzeit 25.0.5.1+2 passt nicht zum Ziel.')
    require(release.get('OS_ARCH') in (('aarch64', 'arm64') if target == 'macos-arm64' else ('x86_64', 'amd64')),
            'Temurin hat die falsche Architektur für ' + target)
    required = {'release', 'lib/modules', *('jmods/' + p.name for p in (home/'jmods').glob('*.jmod'))}
    suffix = '.exe' if target == 'windows-x64' else ''
    required.update('bin/' + tool + suffix for tool in ('java', 'jlink', 'jpackage'))
    if target == 'macos-arm64':
        bundle = home.parent.parent
        subprocess.run(['codesign', '--verify', '--deep', '--strict', str(bundle)], check=True)
        signature = subprocess.run(['codesign', '-dv', '--verbose=4', str(bundle)], check=True,
                                   stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True).stdout
        require('TeamIdentifier=JCDTMS22B4' in signature.splitlines(), 'Ungeprüfte macOS-Signatur von Temurin.')
        return release
    require(archive and archive.is_file(), 'JADV_JDK_ARCHIVE auf das geprüfte originale Temurin-Archiv setzen.')
    hashes = dict(line.split('  ', 1)[::-1] for line in (LEGAL/'game-image/temurin.sha256').read_text().splitlines())
    name = JDK_ARCHIVES[target]
    require(archive.name == name and checksum(archive) == hashes[name], 'Prüfsumme oder Name des Temurin-Archivs stimmt nicht.')
    if suffix:
        with ZipFile(archive) as original:
            compare_jdk(home, required, ((member, lambda: original.open(member)) for member in original.namelist()))
    else:
        with tarfile.open(archive, 'r|gz') as original:
            compare_jdk(home, required, ((entry.name, lambda: original.extractfile(entry))
                                        for entry in original if entry.isfile()))
    return release


def compare_jdk(home, required, members):
    """Tie the tools, module image and jmods actually used to the approved archive."""
    found = set()
    for member, open_member in members:
        path = member.split('/', 1)[-1]
        if path not in required:
            continue
        require(path not in found, 'Uneindeutige Temurin-Datei: ' + path)
        with open_member() as stream:
            require(file_digest(stream, 'sha256').hexdigest() == checksum(home/path),
                    'Installierte Temurin-Datei weicht vom geprüften Archiv ab: ' + path)
        found.add(path)
    require(found == required, 'Datei fehlt im Temurin-Archiv: ' + ', '.join(sorted(required - found)))


def copy_game_core(original, dest):
    """Exclude the unused media before copying the rest of the reviewed engine byte-for-byte."""
    with ZipFile(original) as source, ZipFile(dest, 'w') as package:
        for entry in source.infolist():
            name = entry.filename
            if name.startswith(('Interface/Fonts/', 'Common/VirtualJoystick/')) or name in REMOVED_TEXTURES:
                continue
            package.writestr(entry, source.read(entry))
    with ZipFile(original) as source, ZipFile(dest) as package:
        retained = {name: source.read(name) for name in source.namelist()
                    if not name.startswith(('Interface/Fonts/', 'Common/VirtualJoystick/')) and name not in REMOVED_TEXTURES}
        require(set(retained) == set(package.namelist()) and all(package.read(n) == b for n,b in retained.items()),
                'Unerwartete Änderung am reduzierten jme3-core-Archiv.')


def approved_server(server):
    """Check the standalone demo dependency graph without folding the offline editor into it."""
    with (LEGAL/'server/credits.tsv').open(encoding='utf-8') as stream:
        approved = Counter(row['sha256'] for row in csv.DictReader(stream, delimiter='\t'))
    files = [file for file in (server/'lib').rglob('*.jar')
             if not re.fullmatch(r'org\.jadv\.(world|protocol)-[0-9][^/]*\.jar', file.name)]
    require(approved and Counter(checksum(file) for file in files) == approved,
            'Serverbibliotheken entsprechen nicht der geprüften Paketliste.')
    with ZipFile(server/'quarkus/transformed-bytecode.jar') as archive:
        actual = {name for name in archive.namelist() if name.endswith('.class')}
        expected = {name for name in (LEGAL/'server/changes.txt').read_text().splitlines() if name.endswith('.class')}
        require(actual == expected, 'Geänderte Quarkus-Transformationen benötigen eine Rechteprüfung.')
    releases = list((server/'app').glob('server-*.jar'))
    require(len(releases) == 1, 'Genau ein geprüftes Serverarchiv erforderlich.')
    with ZipFile(releases[0]) as archive:
        for folder in ('server', 'shared'):
            for path in (LEGAL/folder).rglob('*'):
                if path.is_file():
                    name = 'META-INF/jadventure/' + path.relative_to(LEGAL).as_posix()
                    require(archive.read(name) == path.read_bytes(), 'Veraltete eingebettete Serverhinweise: ' + name)
    return server


def stage_payload(stage, target, server):
    """Use a fresh input tree exclusively constructed from accepted artifacts."""
    sources = runpy.run_path(str(ROOT/'scripts/check-rights.py'))
    sources['runtime'](server)
    approved_server(server)
    client = ROOT/'client/target'
    game = list(client.glob('client-[0-9]*.jar'))
    require(len(game) == 1, 'Genau ein gebautes Spielarchiv erforderlich.')
    with ZipFile(game[0]) as jar:
        require('org/jadv/client/PackagedGame.class' in jar.namelist(), 'Paketstarter fehlt im Spielarchiv.')
    shutil.copy2(game[0], stage/'game.jar')
    lib = stage/'lib'
    lib.mkdir()
    for path in sorted((client/'lib').glob('*.jar')):
        if path.name.startswith('jme3-core-'):
            copy_game_core(path, lib/path.name)
        else:
            shutil.copy2(path, lib/path.name)
    demo = stage/'demo'
    demo.mkdir()
    shutil.copy2(server/'quarkus-run.jar', demo)
    for folder in ('app', 'lib', 'quarkus'):
        shutil.copytree(server/folder, demo/folder)
    legal = stage/'legal'
    legal.mkdir()
    for folder in ('shared', 'server', 'game-image'):
        shutil.copytree(LEGAL/folder, legal/folder)
    (legal/'client').mkdir()
    for name in ('ACKNOWLEDGEMENTS.txt','credits.tsv','NeitzelLib-MIT.txt','Temurin-NOTICE.txt'):
        shutil.copy2(LEGAL/'client'/name, legal/'client'/name)
    (stage/'examples').mkdir()
    for name in ('spawns.json', 'muehlenweg.json'):
        shutil.copy2(ROOT/'docs/examples'/name, stage/'examples'/name)
    (stage/'game-image.properties').write_text('target=' + target + '\n', encoding='ascii')
    locked = [path for path in sorted(stage.rglob('*')) if path.is_file()]
    (stage/'payload.sha256').write_text(''.join(f'{checksum(path)}  {path.relative_to(stage).as_posix()}\n' for path in locked), encoding='utf-8')


def runtime_home(image, target):
    """Return the bundled runtime's own java.home for the platform launcher."""
    if target == 'macos-arm64':
        return image/'Contents/runtime/Contents/Home'
    return image/('runtime' if target == 'windows-x64' else 'lib/runtime')


def app_directory(image, target):
    """Return the real payload location generated by jpackage."""
    if target == 'macos-arm64':
        return image/'Contents/app'
    return image/('app' if target == 'windows-x64' else 'lib/app')


def executable(image, target):
    """Return the native launcher path, including the .exe extension on Windows."""
    return image/{'macos-arm64':'Contents/MacOS/JAdventure', 'windows-x64':'JAdventure.exe',
                  'linux-x64':'bin/JAdventure'}[target]


def scan_image(image, target, stage):
    """Verify native exclusions, JDK licences and staged bytes after jpackage copies them."""
    home = runtime_home(image, target)
    text = jdk_release(home)
    java = home/('bin/java.exe' if target == 'windows-x64' else 'bin/java')
    require(java.is_file() and executable(image, target).is_file(), 'Native Startdatei oder Laufzeit fehlt.')
    modules = text.get('MODULES', '').split()
    require(set(MODULES) <= set(modules) and not any(m.startswith('javafx.') for m in modules),
            'Unerwartete Java-Module im Spiel.')
    for library in modules:
        require((home/'legal'/library/'LICENSE').is_file(), 'Temurin-Modullizenz fehlt: ' + library)
    payload = app_directory(image, target)
    for source in stage.rglob('*'):
        if source.is_file():
            actual = payload/source.relative_to(stage)
            require(actual.is_file() and source.read_bytes() == actual.read_bytes(),
                    'Abweichung nach jpackage: ' + actual.name)
    scanned = []
    rejected = re.compile(r'(^javafx[-.]|^terrain-fx|^jadventureeditor|^blender|^angle|^(libegl|libgles|d3dcompiler)|\.(ttf|otf|jmod|blend)$)', re.I)
    for file in sorted(image.rglob('*')):
        if not file.is_file() or file.is_symlink():
            continue
        require(not rejected.search(file.name), 'Ungeprüfter oder für das Spiel entbehrlicher Paketbestand: ' + file.name)
        if file.suffix == '.jar':
            with ZipFile(file) as archive:
                for name in archive.namelist():
                    leaf = name.rsplit('/',1)[-1]
                    require(not rejected.search(leaf), f'Ungeprüfter Inhalt {file.name}!{name}')
                    if name.lower().endswith(('.dll','.so','.dylib')):
                        scanned.append(file.relative_to(image).as_posix() + '!' + name)
    return {'target':target, 'modules':modules, 'nativeJarEntries':scanned}


def epoch():
    """Use a user supplied reproducibility epoch or the tracked change's timestamp."""
    value = os.getenv('SOURCE_DATE_EPOCH') or subprocess.check_output(
        ['git','log','-1','--format=%ct'], cwd=ROOT, text=True).strip()
    return max(315532800, int(value))


def inventory(image):
    """Capture hashes, relative symlinks and executable modes of the actual image tree."""
    for path in [image, *sorted(image.rglob('*'))]:
        mode = stat.S_IMODE(path.lstat().st_mode)
        row = {'path':path.relative_to(image.parent).as_posix(), 'mode':format(mode,'04o')}
        if path.is_symlink():
            link = os.readlink(path)
            require(not os.path.isabs(link) and path.resolve().is_relative_to(image), 'Verweis verlässt das Paket: ' + row['path'])
            row.update(type='symlink', link=link)
        elif path.is_file():
            row.update(type='file', sha256=checksum(path))
        elif path.is_dir():
            row.update(type='directory')
        else:
            raise ValueError('Ungewöhnlicher Paketpfad: ' + row['path'])
        yield row


def create_archive(image, output, target, files, stamp):
    """Archive the exact image with stable member order, time and executable modes."""
    if target == 'linux-x64':
        with output.open('wb') as stream, gzip.GzipFile(fileobj=stream, filename='', mtime=stamp) as compressed:
            with tarfile.open(fileobj=compressed, mode='w') as archive:
                for row in files:
                    source = image.parent/row['path']
                    item = archive.gettarinfo(str(source), arcname=row['path'])
                    item.uid = item.gid = 0
                    item.uname = item.gname = ''
                    item.mtime = stamp
                    if item.isfile():
                        with source.open('rb') as data:
                            archive.addfile(item,data)
                    else:
                        archive.addfile(item)
        return
    date = datetime.fromtimestamp(stamp, timezone.utc).timetuple()[:6]
    with ZipFile(output,'w', compression=ZIP_DEFLATED, compresslevel=6) as archive:
        for row in files:
            name = row['path'] + ('/' if row['type'] == 'directory' else '')
            entry = ZipInfo(name, date_time=date)
            entry.create_system = 3
            entry.compress_type = ZIP_DEFLATED
            entry.external_attr = (int(row['mode'],8) | {'file':stat.S_IFREG,'symlink':stat.S_IFLNK,'directory':stat.S_IFDIR}[row['type']]) << 16
            if row['type'] == 'file':
                with (image.parent/row['path']).open('rb') as source, archive.open(entry,'w') as dest:
                    shutil.copyfileobj(source,dest)
            else:
                archive.writestr(entry, row.get('link',''))


def publication_paths(root, target):
    """Keep the existing names and locations for the three published outputs."""
    image = 'JAdventure.app' if target == 'macos-arm64' else 'JAdventure'
    prefix = 'JAdventure-' + target
    suffix = '.tar.gz' if target == 'linux-x64' else '.zip'
    return root/'app'/image, root/(prefix+suffix), root/(prefix+'.json')


@contextmanager
def publication_lock(root):
    """Serialize short output updates and managed package verification across processes."""
    with (root/'.package.lock').open('a+b') as handle:
        handle.seek(0)
        if os.name == 'nt':
            import msvcrt
            msvcrt.locking(handle.fileno(), msvcrt.LK_LOCK, 1)
        else:
            import fcntl
            fcntl.flock(handle, fcntl.LOCK_EX)
        yield


def exists(path):
    """Count dangling links as occupied paths when saving and restoring prior outputs."""
    return path.exists() or path.is_symlink()


def retire(transaction):
    """Detach recovery data atomically before doing interruptible cleanup."""
    with tempfile.TemporaryDirectory(prefix='.package-cleanup-', dir=transaction.parent,
                                     ignore_cleanup_errors=True) as directory:
        transaction.rename(Path(directory)/'finished')


def recover_publication(transaction, destinations):
    """Restore the previous complete set after failure, or discard a committed backup."""
    if not transaction.exists():
        return
    if not (transaction/'committed').exists():
        previous = (transaction/'previous').read_text(encoding='ascii')
        require(len(previous) == len(destinations) and set(previous) <= {'0', '1'},
                'Paketwiederherstellung unvollständig.')
        for index, (destination, had_file) in enumerate(zip(destinations, previous, strict=True)):
            backup = transaction/f'previous-{index}'
            if had_file == '1' and not exists(backup):
                # The original has not moved yet, or a previous rollback restored it.
                continue
            if exists(destination):
                destination.replace(transaction/f'discard-{index}')
            if had_file == '1':
                backup.replace(destination)
    retire(transaction)


def publish_package(root, target, sources):
    """Publish the verified set together, with rollback and process-crash recovery."""
    destinations = publication_paths(root, target)
    transaction = root/f'.package-{target}.pending'
    with publication_lock(root):
        (root/'app').mkdir(exist_ok=True)
        recover_publication(transaction, destinations)
        previous = ''.join('1' if exists(path) else '0' for path in destinations)
        with tempfile.TemporaryDirectory(prefix='.package-plan-', dir=root) as directory:
            plan = Path(directory)/'plan'
            plan.mkdir()
            (plan/'previous').write_text(previous, encoding='ascii')
            plan.rename(transaction)
        try:
            for index, (destination, had_file) in enumerate(zip(destinations, previous, strict=True)):
                if had_file == '1':
                    destination.replace(transaction/f'previous-{index}')
            for source, destination in zip(sources, destinations, strict=True):
                source.replace(destination)
            (transaction/'committed').touch(exist_ok=False)
        except BaseException:
            recover_publication(transaction, destinations)
            raise
        retire(transaction)


def build(home, target, archive):
    """Validate all inputs and install verified outputs only after building the whole image."""
    require(target == host_target(), 'Ein natives Spielpaket muss auf seiner Zielplattform gebaut werden.')
    release = checked_jdk(home, target, archive)
    TARGET.mkdir(parents=True, exist_ok=True)
    prefix = 'JAdventure-' + target
    with tempfile.TemporaryDirectory(prefix='package-', dir=TARGET) as temporary:
        temp = Path(temporary)
        stage = temp/'input'
        stage.mkdir()
        stage_payload(stage, target, ROOT/'server/target/quarkus-app')
        runtime = temp/'runtime'
        suffix = '.exe' if target == 'windows-x64' else ''
        subprocess.run([home/('bin/jlink'+suffix), '--add-modules',','.join(MODULES),
                        '--no-header-files','--no-man-pages','--strip-debug','--compress','zip-6',
                        '--output',runtime],check=True)
        for file in (runtime/'bin').iterdir():
            if file.is_file() and (target != 'windows-x64' or file.suffix == '.exe') and file.name != 'java'+suffix:
                file.unlink()
        subprocess.run([home/('bin/jpackage'+suffix), '--type','app-image','--name','JAdventure',
                        '--dest',temp/'app', '--input',stage,'--runtime-image',runtime,
                        '--main-jar','game.jar','--main-class','org.jadv.client.PackagedGame'],check=True)
        image = temp/'app'/('JAdventure.app' if target == 'macos-arm64' else 'JAdventure')
        info = scan_image(image,target,stage)
        info['jdk'] = release
        info['files'] = list(inventory(image))
        stamp = epoch()
        name = prefix + ('.tar.gz' if target == 'linux-x64' else '.zip')
        archive = temp/name
        create_archive(image,archive,target,info['files'],stamp)
        info['archive'] = name
        info['sha256'] = checksum(archive)
        report = temp/(prefix+'.json')
        report.write_text(json.dumps(info,indent=2,ensure_ascii=False)+'\n',encoding='utf-8')
        publish_package(TARGET, target, (image, archive, report))
        print(f'Privates Spielpaket {TARGET/name} · {len(info["files"])} Einträge')


def verify_image(image, report, archive):
    """Verify the archive and extracted directory against the exact built inventory."""
    managed = report.parent == TARGET or archive.parent == TARGET or image.parent == TARGET/'app'
    with publication_lock(TARGET) if managed and TARGET.is_dir() else nullcontext():
        if managed:
            host = host_target()
            recover_publication(TARGET/f'.package-{host}.pending', publication_paths(TARGET, host))
        verify_published_image(image, report, archive)


def verify_published_image(image, report, archive):
    """Read one archive and manifest while publication is excluded for managed paths."""
    expected = json.loads(report.read_text(encoding='utf-8'))
    target = expected['target']
    require(target == host_target(), 'Inventar gehört zu einer anderen Plattform: ' + target)
    require(archive.name == expected['archive'] and checksum(archive) == expected['sha256'],
            'Archiv stimmt nicht mit der geprüften Paketliste überein.')
    verify_inventory(image, target, expected['files'])
    if target == 'macos-arm64':
        subprocess.run(['codesign','--verify','--deep','--strict',image],check=True)
    print(f'PACKAGE_INVENTORY_OK {target} {len(expected["files"])}')


def verify_inventory(image, target, recorded):
    """Compare extracted paths and bytes. Windows derives mode bits from file attributes."""
    expected = {row['path']: row for row in recorded}
    require(len(expected) == len(recorded), 'Doppelter Pfad in der Paketliste.')
    actual = {row['path']: row for row in inventory(image)}
    absent = object()
    for name in sorted(expected.keys() | actual.keys()):
        require(name in actual, 'Eintrag fehlt im entpackten Spiel: ' + name)
        require(name in expected, 'Zusätzlicher Eintrag im entpackten Spiel: ' + name)
        before, after = expected[name], actual[name]
        fields = set(before) | set(after)
        if target == 'windows-x64':
            fields.discard('mode')
        changed = sorted(key for key in fields if before.get(key, absent) != after.get(key, absent))
        require(not changed, f'Abweichung im entpackten Spiel: {name} ({", ".join(changed)})')


def main():
    """Build or verify the native package, or exit with a precise input failure."""
    arguments = argparse.ArgumentParser(description=__doc__)
    arguments.add_argument('--jdk', type=Path, help='reviewed Temurin JDK used by Maven')
    arguments.add_argument('--verify-image', type=Path, help='verify an extracted native application image')
    arguments.add_argument('--report', type=Path, help='inventory generated by the image build')
    arguments.add_argument('--archive', type=Path, help='archive checked against the inventory')
    arguments.add_argument('--target', choices=JDK_ARCHIVES)
    args = arguments.parse_args()
    archive = os.getenv('JADV_JDK_ARCHIVE')
    try:
        if args.verify_image:
            require(args.report and args.archive and not args.jdk and not args.target,
                    '--verify-image benötigt --report und --archive.')
            verify_image(args.verify_image.resolve(),args.report.resolve(),args.archive.resolve())
        else:
            require(args.jdk and not args.report and not args.archive, '--jdk für den Paketbau angeben.')
            home = args.jdk.resolve()
            original = Path(archive).resolve() if archive else None
            os.chdir(ROOT)
            build(home, args.target or host_target(), original)
    except (OSError, ValueError, KeyError, subprocess.CalledProcessError) as failure:
        raise SystemExit(str(failure)) from None


if __name__ == '__main__':
    main()
