"""Negative controls. No approvals are created and no project index is touched."""
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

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
    for pattern in ('pom.xml','*/pom.xml','mvnw','mvnw.cmd','scripts/check-rights.py'):
        for p in root.glob(pattern):
            dest = work/p.relative_to(root)
            dest.parent.mkdir(exist_ok=True)
            shutil.copyfile(p,dest)
    check = (sys.executable,'scripts/check-rights.py')
    run('git','init','-q')
    # Compare the reviewed wrapper bytes even when the host normalises CRLF on add.
    run('git','config','--local','core.autocrlf','false')
    run(*check,'inputs')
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
