#!/usr/bin/env python3
"""JAdventure rights review. Inventory and source findings never authorize release."""
# JAdventure rights hook v1
from collections import Counter
import csv
from hashlib import sha256
import json
import os
import platform
from pathlib import Path
import re
import subprocess
import sys
from zipfile import BadZipFile, ZipFile

SELF = Path(__file__)
LEGAL = Path('legal')
LOCK = LEGAL / 'inputs.sha256'
GAME_MODELS = {
    'models/human/wardrobe.glb': '85fc05008b77248be211998eef020f10ae576134ab6a5143a49fb706599f1c77',
    'models/human/wardrobe.json': '97e426c1daa762bec7295278c9860ebd2330fc80d8bdc3f84c2d85ea30c26a16',
    'models/human/wardrobe-simple.glb': 'a516f5bc4a22266f3aece294179867861c513ed2edbe015da1293e8cb02fae94',
    'models/human/wardrobe-simple.json': '338a78d4ce36895b00ffd2a0ded69ec5c28f34493f0ab69baa6210dc39dd44c9',
    'models/human/human-female.glb': '3e9ba088aaa30eb769408af06d8541f10eccd64effcc85d17fb6fd6711b3a411',
    'models/human/human-female.json': 'a53bcd311ab2988a0c3655a9868108b999a5407b20779e9172f57d0d9b4b848c',
    'models/human/human-female-simple.glb': '760087e7bcb81deaa1471c9ba0481aa3b6188a17ef03bf65ac7ae09136bc8471',
    'models/human/human-female-simple.json': '5e58203c940a44c90ecdf39198e4aa226901102e583ad9b225424442e84f5556',
    'models/human/orc-male.glb': '79478324b71fc08e3db73edb2f7a485c7ce1fa74e5dce634b2b4cf68486720a9',
    'models/human/orc-male.json': 'da0d8117574f738020050a9375899007518c4509b2eaa63ebb3594439299d6e5',
    'models/human/orc-male-simple.glb': 'ee9fe171eb996349ed762c955bb61fc3d4095194e190210fd03b28c432cedc1e',
    'models/human/orc-male-simple.json': '9690ba9b96527a5bde439524bf74b6675ddb583b2e5aa1e5c57cdb1ec25cb8dd',
    'models/human/orc-female.glb': '1268b7d4d43b644b595fa46cfa938c104c530ef02011934c8b9c3ca7d1ec6ae5',
    'models/human/orc-female.json': 'd17ef3e86adc07aaa8709803063ad589bc40f9cc584c3820a54929218f23d574',
    'models/human/orc-female-simple.glb': '9ff5bfa837780b258f40aa78fab231e39e770efec8e1e91bbabdccf1c32a6d23',
    'models/human/orc-female-simple.json': 'a30db8933b7c9db9fecbfd1794569d0a1213ef9ec1f4a19ec5947be4b602e3c7',
    'models/human/class-marks.glb': '47d3dd0deed1ddd43363220ad1a3a5bafa1998fe4a30f58f2492aaaf0a64e5da',
    'models/human/class-marks.json': '98da88cfac971db473e307c82909599d91f638890ca2c94c006f2c712e7a78a9',
    'models/human/gear-expansion.glb': '4ff470d71b2d52442bd15979a7b24e327dbbb64315e17900a50eb70e68753be6',
    'models/human/gear-expansion.json': '223e2b9920cb281269016e922b419f4d9b5bca5f02d508d666745a11e0e6f99e',
    'models/human/wearables.glb': 'c25de077e60570950d2e77e4b212052ce7b6254d55c5c57c7f65ff5fd7695430',
    'models/human/wearables.json': '32ecf5d044d4304a4775b79bba148c39744047343e975e253a79ed8b1f87313a',
    'models/human/quality-details.glb': 'b683ac2cadef126a562b55250258d4f03c80cb3ba8d87a5320a70b0ad2e73e2f',
    'models/human/quality-details.json': 'ee4630a2d3a2184a4cdca58b5261b98e2a535f9531c52420529dbddc6314cd20',
    'models/human/gear.glb': 'e228a44c77a63003f9d383d007d1ea1d857804ae426ca76868fa233e85a9202f',
    'models/human/gear.json': 'c2717fee5f25c2f327538b63a0d9754a2caef821748429473280c911387bb651',
    'models/dragon/hatchling.glb': '8e8343b736bc33d63fa1efd9f654ebba4e520a21b63d7a56b3cfeab83076dd15',
    'models/dragon/hatchling.json': '3c7047c96cbc88856c08319fbf7ba1a42df3aa28437552c9b795696b9b819bae',
    'models/dragon/hatchling-simple.glb': '2204c50c8a6ad5bd2bd823db4e40aa2c1f864034225f73d06728fca9d01451e1',
    'models/dragon/hatchling-simple.json': 'd53fcb14b7ccec46808417989c6adead4a3508cc14f8b761801cddcd958a9117',
}


KIT_ROOT = 'protocol/src/main/resources/'
KIT_LOCK = 'legal/shared/build-kit.sha256'
ANIMAL_LOCK = 'legal/animals/approved-animal-models.properties'
ANIMAL_ASSETS = 'content/JAdventure/Assets/Animals/'
ANIMAL_MODELS = 'models/animals/'


def animal_manifest(read):
    """Use the legal catalog that also supplies the trusted world and renderer checks."""
    expected = {f'{family}.{extension}' for family in ('hare', 'rat', 'wolf', 'alpha')
                for extension in ('glb', 'json')}
    entries = {}
    for line in read(ANIMAL_LOCK).decode().splitlines():
        if not line.strip() or line.lstrip().startswith('#'):
            continue
        name, code = line.split('=', 1)
        require(name in expected and name not in entries and re.fullmatch(r'[a-f0-9]{64}', code),
                'Invalid animal model approval: ' + name)
        entries[name] = code
    require(entries.keys() == expected, 'Incomplete animal model approvals')
    return entries


def kit_manifest(read):
    """Read the scoped list of reviewed original tiles and wall pieces."""
    entries = {}
    for line in read(KIT_LOCK).decode().splitlines():
        code, name = line.split('  ', 1)
        require(re.fullmatch(r'[a-f0-9]{64}', code) and
                re.fullmatch(r'build-kit/(?:ground/[a-z-]+\.png|pieces/[a-z-]+\.glb)', name) and
                name not in entries, 'Invalid build kit entry: ' + name)
        entries[name] = code
    require(entries, 'Empty build kit manifest')
    return entries


def kit_archive(path):
    """Require the exact approved resources in the shared runtime archive."""
    entries = kit_manifest(lambda name: Path(name).read_bytes())
    with ZipFile(path) as jar:
        actual = Counter(name for name in jar.namelist() if name.startswith('build-kit/') and not name.endswith('/'))
        require(actual == Counter(entries.keys()), 'Changed packaged courtyard assets')
        for name, code in entries.items():
            require(digest(jar.read(name)) == code, 'Changed packaged build kit asset: ' + name)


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
    for line in read(LOCK.as_posix()).decode().splitlines():
        code, name = line.split('  ', 1)
        expected[name] = code
    actual = {name for name in paths if name != LOCK.as_posix() and
              (name.startswith(('legal/', '.mvn/')) or Path(name).name == 'pom.xml'
               or name in ('mvnw','mvnw.cmd'))}
    for path in ('legal/client/credits.tsv', 'legal/server/credits.tsv',
                 'legal/shared/Apache-2.0.txt', 'legal/shared/JAdventure-MIT.txt',
                 'legal/wrapper/NOTICE.txt', 'pom.xml', 'server/pom.xml', 'client/pom.xml',
                 'editor/pom.xml', 'terrain-fx/pom.xml', 'legal/editor/credits.tsv'):
        require(path in actual, 'Missing rights input: ' + path)
    require(set(expected) == actual, 'Changed input set: ' + str(sorted(set(expected) ^ actual)))
    for path, code in GAME_MODELS.items():
        require(path in paths and digest(read(path)) == code, 'Missing or changed game model: ' + path)
    for name, code in animal_manifest(read).items():
        path = (ANIMAL_ASSETS if name.endswith('.glb') else ANIMAL_MODELS) + name
        require(path in paths and digest(read(path)) == code, 'Missing or changed game model: ' + path)
    kit = kit_manifest(read)
    included = {name.removeprefix(KIT_ROOT) for name in paths if name.startswith(KIT_ROOT + 'build-kit/')}
    require(included == kit.keys(), 'Changed build kit asset list')
    for name, code in kit.items():
        require(digest(read(KIT_ROOT + name)) == code, 'Review changed build kit asset: ' + name)
    for path, code in expected.items():
        require(digest(read(path)) == code, 'Review changed input: ' + path)


def sources():
    paths = []
    for folder, dirs, names in os.walk('.'):
        dirs[:] = [d for d in dirs if d not in ('.git', 'target', 'saves', 'saves-test')]
        paths.extend((Path(folder)/name).as_posix() for name in names)
    inputs(lambda path: Path(path).read_bytes(), paths)
    print('Reviewed inputs match. Inspect all other files and changes manually.')


def runtime(server=None):
    """Check all game class path entries before launch, also comparing shared modules at package time."""
    sources()
    host = platform.system(), platform.machine().lower()
    classifier = {('Darwin', 'arm64'): 'macos-arm64', ('Linux', 'x86_64'): 'linux',
                  ('Windows', 'amd64'): 'windows'}.get(host)
    require(classifier, f'Unreviewed game host: {host}')
    with (LEGAL/'client/credits.tsv').open(encoding='utf-8') as f:
        expected = {r['file']: r['sha256'] for r in csv.DictReader(f, delimiter='\t')
                    if '-natives-' not in r['file'] or r['file'].endswith('-natives-' + classifier + '.jar')}
    target = Path('client/target')
    libs = target/'lib'
    require(libs.is_dir() and not libs.is_symlink(), 'Build the private game runtime first')
    require(not (target/'app').exists(), 'Stale game image. Run a clean build.')
    clients = list(target.glob('client-[0-9]*.jar'))
    require(len(clients) == 1 and not clients[0].is_symlink(), 'Expected one game archive')
    models = dict(GAME_MODELS)
    models.update((ANIMAL_MODELS + name, code) for name, code in animal_manifest(lambda name: Path(name).read_bytes()).items())
    with ZipFile(clients[0]) as jar:
        require('org/jadv/client/Launcher.class' in jar.namelist(), 'Missing game launcher')
        entries = Counter(jar.namelist())
        for path, code in models.items():
            require(entries[path] == 1 and digest(jar.read(path)) == code,
                    'Missing, duplicate or changed packaged model: ' + path)
        for path in jar.namelist():
            if path.endswith('.class'):
                require(path.startswith('org/jadv/client/') and b'javafx/' not in jar.read(path),
                        'Unexpected game class: ' + path)
            else:
                require(path in models or path.endswith('/') or path.startswith('META-INF/'),
                        'Unexpected game resource: ' + path)
    for module in ('world', 'protocol'):
        name = module + clients[0].name.removeprefix('client')
        reference = Path(module)/'target'/name
        if module == 'protocol':
            kit_archive(reference)
        expected[name] = digest(reference.read_bytes())
        if server is not None:
            require(expected[name] == digest((server/'lib/main'/('org.jadv.' + name)).read_bytes()),
                    f'Game differs from server: {name}')
    files = list(libs.iterdir())
    require(all(p.is_file() and not p.is_symlink() for p in files), 'Unexpected game runtime entry')
    require({p.name for p in files} == expected.keys(), 'Unexpected or missing game dependency')
    for p in files:
        require(digest(p.read_bytes()) == expected[p.name], 'Changed game archive: ' + p.name)
    print('Game runtime:', len(files) - 2, 'third-party archives match for', classifier)


def package():
    server = Path('server/target/quarkus-app')
    runtime(server)
    editor = Path('editor/target/app/JAdventureEditor.app')
    for kind in ('editor', 'server'):
        with (LEGAL/kind/'credits.tsv').open() as f:
            rows = list(csv.DictReader(f, delimiter='\t'))
        expected = Counter(r['sha256'] for r in rows)
        if kind == 'editor':
            contents = editor/'Contents'
            files = list((contents/'app').rglob('*.jar'))
            for module in (kind, 'world', 'terrain-fx', 'protocol'):
                jars = list((contents/'app').glob(module+'-[0-9]*.jar'))
                require(len(jars) == 1, f'{kind} needs one {module} archive')
                archive = jars[0]
                reference = (server/'lib/main'/('org.jadv.' + archive.name)
                             if module in ('world', 'protocol') else Path(module)/'target'/archive.name)
                require(reference.is_file() and archive.read_bytes() == reference.read_bytes(),
                        f'{kind} differs from {reference}')
                files.remove(archive)
            files += list((Path(kind)/'target/fx-modules').glob('*.jar'))
            home = contents/'runtime/Contents/Home'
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
        notices = {'server': {p.removeprefix(prefix): digest(jar.read(p))
                              for p in jar.namelist() if p.startswith(prefix) and not p.endswith('/')}}
    folder = editor/'Contents/app/legal'
    notices['editor'] = {p.relative_to(folder).as_posix(): digest(p.read_bytes())
                         for p in folder.rglob('*') if p.is_file()}
    for name, actual in notices.items():
        prefixes = ('shared/', name+'/')
        if name == 'editor':
            prefixes += ('client/javafx/', 'client/Temurin-NOTICE.txt')
        required = {key:value for key,value in expected.items() if key.startswith(prefixes)}
        mismatch = sorted(k for k in actual.keys() | required.keys() if actual.get(k) != required.get(k))
        require(not mismatch, f'{name} notices changed or stale: {mismatch}. Run a clean build.')
    subprocess.run([sys.executable, 'scripts/check-macos.py', editor], check=True)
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
        elif cmd == 'runtime':
            runtime()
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
    except (BadZipFile,OSError,ValueError,KeyError,subprocess.CalledProcessError) as error:
        raise SystemExit(str(error))
