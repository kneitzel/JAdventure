"""Negative controls. No approvals are created and no project index is touched."""
import csv
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import warnings
from zipfile import ZipFile

root = Path(__file__).resolve().parents[1]
env = {k:v for k,v in os.environ.items() if not k.startswith('GIT_')}


def run(*args, expected=None):
    result = subprocess.run(args,cwd=work,env=env,capture_output=True,text=True)
    if expected is None:
        result.check_returncode()
    elif result.returncode == 0 or expected not in result.stderr:
        raise RuntimeError((args,result.stderr))


with tempfile.TemporaryDirectory() as tmp:
    work = Path(tmp)
    for name in ('legal','.mvn'):
        shutil.copytree(root/name,work/name)
    variants = ('human/wardrobe', 'human/wardrobe-simple', 'human/gear', 'human/class-marks', 'human/gear-expansion', 'human/wearables', 'human/quality-details',
                'human/human-female', 'human/human-female-simple', 'human/orc-male',
                'human/orc-male-simple', 'human/orc-female', 'human/orc-female-simple',
                'dragon/hatchling', 'dragon/hatchling-simple')
    model_paths = (f'models/{name}.{ext}' for name in variants for ext in ('glb', 'json'))
    models = {path: path for path in model_paths}
    for animal in ('hare', 'rat', 'wolf', 'alpha'):
        descriptor = f'models/animals/{animal}.json'
        models[descriptor] = descriptor
        models[f'models/animals/{animal}.glb'] = f'content/JAdventure/Assets/Animals/{animal}.glb'
    for pattern in (*models.values(), 'pom.xml','*/pom.xml','mvnw','mvnw.cmd','scripts/check-rights.py'):
        for p in root.glob(pattern):
            dest = work/p.relative_to(root)
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(p,dest)
    check = (sys.executable,'scripts/check-rights.py')
    run('git','init','-q')
    # Compare the reviewed wrapper bytes even when the host normalises CRLF on add.
    run('git','config','--local','core.autocrlf','false')
    kit = Path('protocol/src/main/resources/build-kit')
    shutil.copytree(root/kit, work/kit)
    run(*check,'inputs')
    missing_tile = work/kit/'ground/earth.png'
    tile_image = missing_tile.read_bytes()
    missing_tile.unlink()
    run(*check, 'inputs', expected='Changed build kit asset list')
    missing_tile.write_bytes(b'unreviewed')
    run(*check, 'inputs', expected='Review changed build kit asset')
    missing_tile.write_bytes(tile_image)
    # No Java or network needed. Test a stale game image and an injected dependency
    # before the launcher can execute anything. All fake archives stay in this profile.
    runtime = work/'client/target'
    lib = runtime/'lib'
    lib.mkdir(parents=True)
    (runtime/'app').mkdir()
    run(*check, 'runtime', expected='Stale game image')
    (runtime/'app').rmdir()
    game = runtime/'client-0.jar'
    with ZipFile(game, 'w') as archive:
        archive.writestr('org/jadv/client/Launcher.class', b'')
    run(*check, 'runtime', expected='Missing, duplicate or changed packaged model')
    for model, source in models.items():
        original = (work/source).read_bytes()
        (work/source).write_bytes(b'unreviewed')
        run(*check, 'inputs', expected='Missing or changed game model: ' + source)
        (work/source).write_bytes(original)
        for contents in ([b'unreviewed'], [b'unreviewed', original]):
            with ZipFile(game, 'w') as archive, warnings.catch_warnings():
                warnings.filterwarnings('ignore', 'Duplicate name:', UserWarning)
                archive.writestr('org/jadv/client/Launcher.class', b'')
                for other, other_source in models.items():
                    if other != model:
                        archive.write(work/other_source, other)
                for data in contents:
                    archive.writestr(model, data)
            run(*check, 'runtime', expected='Missing, duplicate or changed packaged model: ' + model)
    with ZipFile(game, 'w') as archive:
        archive.writestr('org/jadv/client/Launcher.class', b'')
        for model, source in models.items():
            archive.write(work/source, model)
        archive.writestr('models/human/rover.blend', b'')
    run(*check, 'runtime', expected='Unexpected game resource')
    with ZipFile(game, 'w') as archive:
        archive.writestr('org/jadv/client/Launcher.class', b'')
        for model, source in models.items():
            archive.write(work/source, model)
    for module in ('world', 'protocol'):
        (work/module/'target').mkdir(parents=True)
        for folder in (lib, work/module/'target'):
            (folder/f'{module}-0.jar').touch()
    protocol = work/'protocol/target/protocol-0.jar'
    with ZipFile(protocol, 'w'):
        pass
    run(*check, 'runtime', expected='Changed packaged courtyard assets')
    with ZipFile(protocol, 'w') as archive:
        for path in (work/kit).rglob('*'):
            if path.is_file():
                archive.write(path, 'build-kit/' + path.relative_to(work/kit).as_posix())
    shutil.copyfile(protocol, lib/protocol.name)
    family = {'darwin': 'macos-arm64', 'linux': 'linux', 'win32': 'windows'}[sys.platform]
    with (work/'legal/client/credits.tsv').open(encoding='utf-8') as f:
        for row in csv.DictReader(f, delimiter='\t'):
            name = row['file']
            if '-natives-' not in name or name.endswith(f'-natives-{family}.jar'):
                (lib/name).touch()
    extra = lib/'unreviewed.jar'
    extra.touch()
    run(*check, 'runtime', expected='Unexpected or missing game dependency')
    extra.unlink()
    run(*check, 'runtime', expected='Changed game archive')
    for module in ('protocol', 'world', 'client'):
        shutil.rmtree(work/module/'target')
    if sys.platform == 'darwin':
        wrong = work/'other-jdk'
        (wrong/'bin').mkdir(parents=True)
        for name in ('java','jpackage'):
            (wrong/'bin'/name).symlink_to('/usr/bin/false')
        (wrong/'release').write_text('IMPLEMENTOR="Homebrew"\nOS_ARCH="aarch64"\nOS_NAME="Darwin"\n')
        run('/bin/sh','-ec','JADV_JAVA_HOME="$PWD/other-jdk"; . .mvn/temurin.sh',
            expected='Eclipse Temurin')
        shutil.rmtree(wrong)
    hook = work/'.git/hooks/pre-commit'
    hook.parent.mkdir(exist_ok=True)
    hook.write_text('unrelated')
    run(*check,'install',expected='Refusing')
    hook.unlink()
    run(*check,'install')
    run(*check,'doctor')
    run('git','add','.')
    run(hook,expected='After manual review only')
    (work/'pom.xml').write_text('modified')
    run(*check,'inputs',expected='Review changed input')
    run(hook,expected='After manual review only')
    run('git','add','pom.xml')
    run(hook,expected='Review changed input')
    (work/'legal/wrapper/NOTICE.txt').unlink()
    run(*check,'inputs',expected='Missing rights input')
    run(*check,'check','legal','test','missing.json',expected='BLOCKED')
    (work/'incomplete.json').write_text('{}')
    run(*check,'check','legal','test','incomplete.json',expected='BLOCKED')
    (work/'legal/external').symlink_to('../pom.xml')
    run(*check,'inventory','legal',expected='External symlink')
print('OK: isolated hook, input, notice and distribution controls')
