#!/usr/bin/env python3
"""JAdventure rights review. Inventory and source findings never authorize release."""
# JAdventure rights hook v1
from collections import Counter
import csv
from hashlib import sha256
import json
from pathlib import Path
import re
import subprocess
import sys
from zipfile import ZipFile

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
    """Cover both legal files and switches that can change the dependency graph."""
    expected = {}
    for line in read(str(LOCK)).decode().splitlines():
        code, name = line.split('  ', 1)
        expected[name] = code
    actual = {name for name in paths if name != str(LOCK) and
              (name.startswith(('legal/', '.mvn/')) or Path(name).name == 'pom.xml'
               or name in ('mvnw','mvnw.cmd'))}
    for path in ('legal/client/credits.tsv', 'legal/server/credits.tsv',
                 'legal/shared/Apache-2.0.txt', 'legal/shared/JAdventure-MIT.txt',
                 'legal/wrapper/NOTICE.txt', 'pom.xml', 'server/pom.xml', 'client/pom.xml'):
        require(path in actual, 'Missing rights input: ' + path)
    require(set(expected) == actual, 'Changed input set: ' + str(sorted(set(expected) ^ actual)))
    for path, code in expected.items():
        require(digest(read(path)) == code, 'Review changed input: ' + path)


def sources():
    paths = [str(p) for p in Path('.').rglob('*') if p.is_file()
             and not {'.git','target','saves','saves-test'} & set(p.parts)]
    inputs(lambda path: Path(path).read_bytes(), paths)
    print('Reviewed inputs match. Inspect all other files and changes manually.')


def package():
    sources()
    server = Path('server/target/quarkus-app')
    client = Path('client/target/app/JAdventure.app/Contents')
    for kind in ('client', 'server'):
        with (LEGAL/kind/'credits.tsv').open() as f:
            rows = list(csv.DictReader(f, delimiter='\t'))
        expected = Counter(r['sha256'] for r in rows)
        if kind == 'client':
            # Offline editing uses the very same first-party world implementation as the server.
            worlds = list((client/'app').glob('world-[0-9]*.jar'))
            require(len(worlds) == 1, 'Expected one editor world module')
            world = worlds[0]
            reference = server/'lib/main'/('org.jadv.' + world.name)
            require(reference.is_file() and world.read_bytes() == reference.read_bytes(),
                    'Editor world module differs from server')
            files = [p for p in (client/'app').rglob('*.jar')
                     if p != world and not re.fullmatch(r'(client|protocol)-[0-9][^/]*\.jar', p.name)]
            files += list(Path('client/target/fx-modules').glob('*.jar'))
            home = client/'runtime/Contents/Home'
            modules = re.search('MODULES="([^"]+)"', (home/'release').read_text())[1].split()
            require({m for m in modules if m.startswith('javafx.')} ==
                    {r['coordinate'].split(':')[1].replace('-','.') for r in rows
                     if r['coordinate'].startswith('org.openjfx:')}, 'Changed JavaFX modules')
            for module in modules:
                if not module.startswith('javafx.'):
                    require((home/'legal'/module/'LICENSE').is_file(), 'Missing license: '+module)
        else:
            files = [p for p in (server/'lib').rglob('*.jar') if not
                     re.fullmatch(r'org\.jadv\.(world|protocol)-[0-9][^/]*\.jar', p.name)]
            with ZipFile(server/'quarkus/transformed-bytecode.jar') as jar:
                actual = {n for n in jar.namelist() if n.endswith('.class')}
            recorded = {n for n in (LEGAL/'server/changes.txt').read_text().splitlines() if n.endswith('.class')}
            require(actual == recorded, 'Changed transformed classes')
        require(expected and expected == Counter(digest(p.read_bytes()) for p in files),
                'Unexpected or missing dependency: '+kind)
        print(kind, len(files), 'third-party archives match')
    with ZipFile(next((server/'app').glob('server-*.jar'))) as jar:
        prefix = 'META-INF/jadventure/'
        expected = {p.relative_to(LEGAL).as_posix(): digest(p.read_bytes())
                    for p in LEGAL.rglob('*') if p.is_file()}
        for name, actual in (
            ('client', {p.relative_to(client/'app/legal').as_posix(): digest(p.read_bytes())
                        for p in (client/'app/legal').rglob('*') if p.is_file()}),
            ('server', {p.removeprefix(prefix): digest(jar.read(p))
                        for p in jar.namelist() if p.startswith(prefix) and not p.endswith('/')}),
        ):
            required = {key:value for key,value in expected.items() if key.startswith(('shared/',name+'/'))}
            mismatch = sorted(k for k in actual.keys() | required.keys() if actual.get(k) != required.get(k))
            require(not mismatch, f'{name} notices changed or stale: {mismatch}. Run a clean build.')
    subprocess.run([sys.executable, 'scripts/check-macos.py'], check=True)
    print('Packaged notices match. No distribution approval.')


def hooks(command):
    require(subprocess.run(['git','config','--get','core.hooksPath'],
                               stdout=subprocess.DEVNULL).returncode == 1, 'Custom hooks path. Inspect manually.')
    require(Path(git('rev-parse','--show-toplevel')).resolve() == Path.cwd().resolve()
            and Path('legal/inputs.sha256').is_file(), 'Run from JAdventure root')
    files = [Path(git('rev-parse','--git-path','hooks/'+name)) for name in ('pre-commit','pre-push')]
    for file in files:
        require(not file.is_symlink() and (not file.exists() or
                file.read_bytes().splitlines()[2:3] == [b'# JAdventure rights hook v1']),
                'Refusing to replace unrelated hook: '+str(file))
    for file in files:
        if command == 'install':
            file.parent.mkdir(exist_ok=True, parents=True)
            file.write_bytes(SELF.read_bytes())
            file.chmod(0o755)
        require(file.is_file() and file.read_bytes() == SELF.read_bytes() and
                file.stat().st_mode & 0o111, 'Install current hook: '+str(file))
    print('JAdventure pre-commit and pre-push installed')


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
    record = Path(git('rev-parse','--git-path','jadventure-rights'))/(key+'.json')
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
    require(decision.get('project') == 'JAdventure' and decision.get('approved') is True and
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
        elif cmd == 'packages':
            package()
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
    except (OSError,ValueError,KeyError,subprocess.CalledProcessError) as error:
        raise SystemExit(str(error))
