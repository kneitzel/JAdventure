#!/usr/bin/env python3
"""JAdventure V2 rights review. Inventory and source findings never authorize release."""
# JAdventure V2 rights hook v1
from collections import Counter
import csv
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import subprocess
import sys
from zipfile import BadZipFile, ZipFile

SELF = Path(__file__)
LEGAL = Path('legal')
LOCK = LEGAL / 'inputs.sha256'


def require(ok, message):
    if not ok:
        raise SystemExit(message)


def digest(data):
    return sha256(data).hexdigest()


def git(*args):
    return subprocess.check_output(['git', *args]).decode().strip()


def inputs(read, paths):
    """Match the reviewed V2 build and legal inputs."""
    expected = {}
    for line in read(LOCK.as_posix()).decode().splitlines():
        code, name = line.split('  ', 1)
        require(re.fullmatch(r'[a-f0-9]{64}', code) and name not in expected,
                'Invalid rights input entry: ' + name)
        expected[name] = code
    actual = {name for name in paths if name != LOCK.as_posix() and
              (name.startswith(('legal/', '.mvn/')) or Path(name).name == 'pom.xml'
               or name in ('LICENSE', 'mvnw', 'mvnw.cmd', 'protocol/src/main/resources/account.proto'))}
    for path in ('LICENSE', 'pom.xml', 'protocol/pom.xml', 'server/pom.xml', 'client/pom.xml',
                 'protocol/src/main/resources/account.proto', 'legal/server/credits.tsv',
                 'legal/server/SOURCES.txt', 'legal/client/credits.tsv', 'legal/client/NOTICE.txt',
                 'legal/shared/JAdventure-MIT.txt',
                 'legal/shared/Protobuf-LICENSE.txt', 'legal/wrapper/NOTICE.txt'):
        require(path in actual, 'Missing rights input: ' + path)
    require(expected.keys() == actual, 'Changed input set: ' + str(sorted(expected.keys() ^ actual)))
    for path, code in expected.items():
        require(digest(read(path)) == code, 'Review changed input: ' + path)
    artwork = original_resources(read('legal/client/original-models.sha256'))
    actual_artwork = {name for name in paths if name.startswith('client/src/main/resources/original/')}
    require(artwork.keys() == actual_artwork, 'Changed original artwork set: ' + str(sorted(artwork.keys() ^ actual_artwork)))
    for path, code in artwork.items():
        require(digest(read(path)) == code, 'Review changed original artwork: ' + path)


def original_resources(manifest):
    """Read the reviewed stock client artwork inventory."""
    expected = {}
    prefix = 'client/src/main/resources/original/'
    for line in manifest.decode().splitlines():
        code, name = line.split('  ', 1)
        require(re.fullmatch(r'[a-f0-9]{64}', code) and name.startswith(prefix)
                and '..' not in Path(name).parts and name not in expected,
                'Invalid original artwork manifest entry: ' + name)
        expected[name] = code
    require(expected, 'Missing original client artwork')
    return expected


def sources():
    """Check all build inputs in the checkout, including new files."""
    paths = []
    for folder, dirs, names in os.walk('.'):
        dirs[:] = [name for name in dirs if name not in ('.git', 'target', 'saves', 'saves-test')]
        paths.extend((Path(folder) / name).as_posix() for name in names)
    inputs(lambda path: Path(path).read_bytes(), paths)
    print('Reviewed inputs match. Inspect all other files and changes manually.')


def protocol_archive():
    """Find the single protocol jar built by the project."""
    archives = sorted(Path('protocol/target').glob('protocol-*.jar'))
    require(len(archives) == 1, 'Build the V2 protocol module with clean package')
    return archives[0]


def check_runtime(protocol, application='server', headless=False):
    """Compare each application's packaged dependencies with its own V2 catalogue."""
    server = application == 'server'
    prefix = 'de.jadventure.' if server else ''
    libs = (Path('server/target/quarkus-app/lib') if server else Path('client/target/app/lib'))
    with (LEGAL / application / 'credits.tsv').open(encoding='utf-8') as stream:
        rows = csv.DictReader(stream, delimiter='\t')
        expected = Counter(((row['coordinate'].split(':', 1)[0] + '.' if server else '') + row['file'], row['sha256'])
                           for row in rows if not headless or not row['file'].endswith('-natives-macos-arm64.jar'))
    require(expected, 'Missing runtime catalogue')
    catalogue_size = sum(expected.values())
    expected[(prefix + protocol.name, digest(protocol.read_bytes()))] += 1
    actual = Counter((path.name, digest(path.read_bytes())) for path in libs.rglob('*.jar'))
    missing = sorted(name for name, _ in (expected - actual))
    extra = sorted(name for name, _ in (actual - expected))
    require(actual == expected, f'Runtime archives differ. Missing or changed: {missing}. Extra or changed: {extra}')
    print(f'{catalogue_size} V2 {application} catalogue archives and the local protocol archive match.')


def check_archive(archive, paths):
    """Check that the archive contains the unchanged source notice files."""
    with ZipFile(archive) as jar:
        for path in paths:
            entry = 'META-INF/jadventure/' + path.relative_to(LEGAL).as_posix()
            require(jar.read(entry) == path.read_bytes(), 'Changed packaged notice: ' + entry)


def package():
    """Check both artifacts and the accompanying runtime without approving delivery."""
    sources()
    protocol = protocol_archive()
    server = sorted(Path('server/target/quarkus-app/app').glob('server-*.jar'))
    require(len(server) == 1, 'Build the V2 server with clean package')
    check_runtime(protocol)
    check_archive(protocol, [LEGAL / 'shared/JAdventure-MIT.txt', LEGAL / 'shared/Protobuf-LICENSE.txt'])
    check_archive(server[0], [path for area in ('shared', 'server')
                              for path in (LEGAL / area).rglob('*') if path.is_file()])
    print('Packaged notices match. No distribution approval.')


def client_package(headless=False):
    """Check the native macOS package or the Java-only client used by headless probes."""
    sources()
    archives = sorted(Path('client/target/app').glob('client-*.jar'))
    require(len(archives) == 1, 'Build the V2 client with clean package')
    check_runtime(protocol_archive(), 'client', headless)
    check_archive(archives[0], [LEGAL / 'shared' / name for name in
                              ('JAdventure-MIT.txt', 'Apache-2.0.txt', 'Protobuf-LICENSE.txt')])
    check_archive(archives[0], [path for path in (LEGAL / 'client').iterdir() if path.is_file()])
    artwork = original_resources((LEGAL / 'client/original-models.sha256').read_bytes())
    packaged = {name.removeprefix('client/src/main/resources/'): code for name, code in artwork.items()}
    with ZipFile(archives[0]) as jar:
        actual = {name for name in jar.namelist() if name.startswith('original/') and not name.endswith('/')}
        require(actual == packaged.keys(), 'Packaged original artwork set differs')
        for path, code in packaged.items():
            require(digest(jar.read(path)) == code, 'Packaged original artwork differs: ' + path)
    print(f'{len(packaged)} original client resources and packaged notices match. No distribution approval.')


def hooks(command):
    require(subprocess.run(['git','config','--get','core.hooksPath'],
                               stdout=subprocess.DEVNULL).returncode == 1, 'Custom hooks path. Inspect manually.')
    require(Path(git('rev-parse','--show-toplevel')).resolve() == Path.cwd().resolve()
            and Path('legal/inputs.sha256').is_file(), 'Run from JAdventure-v2 root')
    files = [Path(git('rev-parse','--git-path','hooks/'+name)) for name in ('pre-commit','pre-push')]
    for file in files:
        require(not file.is_symlink() and (not file.exists() or
                file.read_bytes().splitlines()[2:3] == [b'# JAdventure V2 rights hook v1']),
                'Refusing to replace unrelated hook: '+str(file))
    for file in files:
        if command == 'install':
            file.parent.mkdir(exist_ok=True, parents=True)
            file.write_bytes(SELF.read_bytes())
            file.chmod(0o755)
        require(file.is_file() and file.read_bytes() == SELF.read_bytes() and
                file.stat().st_mode & 0o111, 'Install current hook: '+str(file))
    print('JAdventure V2 pre-commit and pre-push installed')


def review(commit, args=()):
    if commit:
        require(re.fullmatch('[a-f0-9]{40,64}',commit), 'Use a full commit ID')
        tree, *parents = git('show','-s','--format=%T %P',commit).split()
    else:
        tree = git('write-tree')
        parents = git('rev-parse','--verify','--quiet','HEAD').split() if subprocess.run(
            ['git','rev-parse','--verify','--quiet','HEAD'],stdout=subprocess.DEVNULL).returncode == 0 else []
        merge = Path(git('rev-parse','--git-path','MERGE_HEAD'))
        if merge.exists():
            parents.extend(merge.read_text().split())
        files = git('ls-tree','-r','--name-only','-z',tree).split('\0')
        inputs(lambda path: subprocess.check_output(['git','show',tree+':'+path]),files)
    key = digest(' '.join([tree,*parents]).encode())
    record = Path(git('rev-parse','--git-path','jadventure-v2-rights'))/(key+'.json')
    name = 'review '+commit if commit else 'record'
    hint = f"After manual review only: python3 scripts/check-rights.py {name} {key} 'finding' 'evidence'"
    if args:
        require(len(args)==3 and args[0]==key and len(args[1].strip())>=20 and
                len(args[2].strip())>=6, hint)
        record.parent.mkdir(exist_ok=True,parents=True)
        record.write_text(json.dumps(dict(tree=tree,parents=parents,finding=args[1],evidence=args[2]))+'\n')
    require(record.is_file(), hint)
    found = json.loads(record.read_text())
    require(found.get('tree')==tree and found.get('parents')==parents and
            found.get('finding') and found.get('evidence'), hint)
    print('Local rights finding:',key)


def push():
    for line in sys.stdin:
        _, new, _, old = line.split()
        if not new.strip('0'):
            continue
        tip = git('rev-parse','--verify',new+'^{commit}')
        revisions = [tip]
        if old.strip('0'):
            revisions.append('^'+git('rev-parse','--verify',old+'^{commit}'))
        for oid in git('rev-list','--reverse',*revisions).splitlines():
            review(oid)


def inventory(root):
    require(root.is_dir() and not root.is_symlink(), 'Specify the final directory')
    rows = []
    for path in sorted(root.rglob('*')):
        name = path.relative_to(root).as_posix()
        if path.is_symlink():
            require(not path.readlink().is_absolute() and path.resolve(strict=True).is_relative_to(root.resolve()),
                    'External symlink: '+name)
            rows.append([name,'link',str(path.readlink())])
        elif path.is_file():
            rows.append([name,path.stat().st_mode & 0o777,digest(path.read_bytes())])
        else:
            require(path.is_dir(), 'Unsupported file: '+name)
    require(rows, 'Empty inventory')
    return rows


def delivery(root, destination, approval):
    rows = inventory(root)
    require(approval.is_file(), 'BLOCKED: no separate distribution decision')
    decision = json.loads(approval.read_text())
    require(decision.get('project') == 'JAdventure-v2' and decision.get('approved') is True and
            decision.get('destination') == destination and destination.strip() and
            decision.get('files') == rows and decision.get('open') == [] and
            all(isinstance(decision.get(k),str) and decision[k].strip()
                for k in ('owner','date','rights','notices','sources','version')),
            'BLOCKED: missing, unresolved or stale distribution evidence')
    print('Matches local decision. Confirm identity, scope and publication authority manually.')


if __name__ == '__main__':
    args = sys.argv[1:]
    cmd = SELF.name if SELF.name in ('pre-commit','pre-push') else (args.pop(0) if args else '')
    try:
        if cmd in ('install','doctor'):
            hooks(cmd)
        elif cmd == 'inputs':
            sources()
        elif cmd == 'runtime':
            check_runtime(protocol_archive())
        elif cmd == 'packages':
            package()
        elif cmd in ('client', 'client-headless'):
            client_package(cmd == 'client-headless')
        elif cmd == 'pre-commit':
            review(None)
        elif cmd == 'record':
            review(None,args)
        elif cmd == 'review' and args:
            review(args[0],args[1:])
        elif cmd == 'pre-push':
            push()
        elif cmd == 'inventory' and len(args)==1:
            print(json.dumps(inventory(Path(args[0])),indent=2))
        elif cmd == 'check' and len(args)==3:
            delivery(Path(args[0]),args[1],Path(args[2]))
        else:
            raise SystemExit('See docs/RIGHTS.md for review commands')
    except (BadZipFile,OSError,ValueError,KeyError,subprocess.CalledProcessError) as error:
        raise SystemExit(str(error))
