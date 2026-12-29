#!/usr/bin/env python3
"""Check both authored settlements and all animal poses in the native client on H2 and Compose PostgreSQL."""

import argparse
import hashlib
import os
from pathlib import Path
import re
import runpy
import secrets
import shutil
import subprocess
import sys
import tempfile

from test_processes import stop_all


PROJECT = Path(__file__).resolve().parents[1]
ASSETS = PROJECT / 'content' / 'JAdventure'
MAVEN = [PROJECT / 'mvnw', '-o', '-B', '-ntp', '-Dquarkus.analytics.disabled=true']
DISTRICTS = ('alderwell', 'clayspear')
PLAY_VIEWS = ('settlement', 'quest-offer', 'quest-active', 'pinned-journal', 'hare',
              'reopened-journal', 'merchant', 'hostile-wolf')
FAMILIES = ('hare', 'rat', 'wolf', 'alpha')
POSES = ('idle', 'walk', 'run', 'attack', 'hit', 'death', 'dead')


def run(args, *, cwd=PROJECT, env=None, log=None, timeout=360):
    """Run one private probe. Keep detailed output only when it contains no account password."""
    if log is None:
        subprocess.run(args, cwd=cwd, env=env, timeout=timeout, check=True)
        return ''
    with subprocess.Popen(args, cwd=cwd, env=env, stdout=subprocess.PIPE,
                          stderr=subprocess.STDOUT) as child:
        try:
            output, _ = child.communicate(timeout=timeout)
        finally:
            stop_all(child)
    password = (env or {}).get('JADV_TEST_SECRET')
    secret_file = (env or {}).get('JADV_TEST_M2_ANIMAL_PASSWORD_FILE')
    if secret_file is not None:
        password = Path(secret_file).read_text().strip()
    if password and password.encode() in output:
        raise RuntimeError('The probe attempted to print a disposable password.')
    log.write_bytes(output)
    if child.returncode:
        raise RuntimeError(f'{log.name} exited with {child.returncode}')
    return output.decode(errors='replace')


def frame_proof(output, *, compose=None):
    """Capture ordinary server frames independently of the calibrated rendering poses."""
    frames = output / 'ordinary-frame-packets'
    env = {key: value for key, value in os.environ.items() if not key.startswith('JADV_TEST_M2_ANIMAL_')}
    method = 'publishesSelectableAnimalAppearancesAndPermittedTerrain'
    if compose is not None:
        env.update(JADV_TEST_M2_ANIMAL_JDBC=f'jdbc:postgresql://127.0.0.1:{compose.db}/jadventure',
                   JADV_TEST_M2_ANIMAL_PASSWORD_FILE=str(compose.password))
        method = 'publishesSelectableAnimalAppearancesFromPostgres'
    log = run([*MAVEN, '-pl', 'server', '-am', '-Dtest=AnimalVisitProofTest#' + method,
               '-Dsurefire.failIfNoSpecifiedTests=false', '-Djadventure.animal.proof=' + str(frames), 'test'],
              env=env, log=output / 'ordinary-frames.log')
    fingerprints = re.findall(r'^ORDINARY_ANIMAL_EDITION ([0-9a-f]{64})$', log, re.M)
    if len(fingerprints) != 1 or any(not (frames / f'{family}.{kind}').is_file()
                                     for family in FAMILIES for kind in ('packet', 'terrain', 'selection')):
        raise RuntimeError('The four ordinary animal observations or their edition were missing.')
    (output / 'world-fingerprint.txt').write_text(fingerprints[0] + '\n')
    return frames


class NativeClient:
    """Use the audited packaged player and its established per-window startup options."""

    def __init__(self):
        self.launcher = runpy.run_path(str(PROJECT / 'scripts' / 'start-game.py'))
        self.classpath = str(PROJECT / 'client/target/test-classes') + os.pathsep + self.launcher['prepare']()
        self.archive, = (PROJECT / 'client/target').glob('client-[0-9]*.jar')

    def check(self, java_class, args, home, log, **settings):
        home.mkdir()
        command = self.launcher['command'](self.classpath, str(home), ['--check-start'])
        command[-2:] = [f'org.jadv.client.{java_class}', *map(str, args)]
        env = dict(PATH=os.environ['PATH'], HOME=str(home), **settings)
        return run(command, cwd=home, env=env, log=log, timeout=240)

    def visit(self, stage, role, url, output, password, certificate):
        """Use the same M1 player program in fresh and reopened game sessions."""
        view_log = output / f'play-{stage.name}-{role}.log'
        result = self.check('M1NativeCheck', (url, stage, role), stage / f'{role}-home', view_log,
                            JADV_TEST_SECRET=password, JADV_TEST_M1_STAGE=stage.name,
                            JADV_TEST_M1_EVIDENCE=str(output / 'play'), JADV_TEST_M2_CERTIFICATE=str(certificate))
        lines = result.splitlines()
        if lines.count('WINDOW_OK') != 1 or lines.count('WINDOW_CLOSED') != 1:
            raise RuntimeError(f'{view_log.name} did not confirm the real player window')
        for line in lines:
            if re.fullmatch(r'M1_NATIVE [a-z]+ [a-z-]+', line):
                print(line, flush=True)

    def animals(self, frames, output, scratch):
        """Sample approved packaged rigs for seven named phases and the contact and interruption controls."""
        path = output / 'calibrated-animal-poses'
        log = self.check('AnimalSceneCheck', (frames, path, 'standard'), scratch / 'animal-home',
                         output / 'calibrated-animal-poses.log')
        files = [path / f'{family}-{pose}.png' for family in FAMILIES for pose in (*POSES, 'ordinary')]
        if any(not entry.is_file() for entry in files) or not re.search(r'^ANIMAL_SCENE_OK standard scenes=45 ', log, re.M):
            raise RuntimeError('The packaged renderer did not confirm the full animal phase matrix.')
        for line in log.splitlines():
            if line.startswith(('ANIMAL_SCENE_OK ', 'ANIMAL_ORDINARY ')):
                print(line, flush=True)


def check_images(output):
    """Require each canonical real-player photograph for both landscapes."""
    if any(not (output / 'play' / f'{district}-{view}.png').is_file()
           for district in DISTRICTS for view in PLAY_VIEWS):
        raise RuntimeError('A settlement, quest, reopened trade or danger-ring frame is missing.')
    print('M2_NATIVE_PLAY settlements=2 photographs=16 cold-start=verified', flush=True)


def check_h2(client, output):
    """Keep the original H2 cold-start and desktop driver."""
    output.mkdir()
    run([sys.executable, '-B', PROJECT / 'scripts/check-accounts.py', '--m1-native', output / 'play'],
        log=output / 'play-driver.log', timeout=900)
    check_images(output)
    frames = frame_proof(output)
    with tempfile.TemporaryDirectory(prefix='m2-h2-render-') as scratch:
        client.animals(frames, output, Path(scratch))


def check_postgres(client, output, image):
    """Use a private Compose test deployment, real players and an exclusive ordinary-frame probe."""
    output.mkdir()
    (output / 'play').mkdir()
    compose = runpy.run_path(str(PROJECT / 'scripts' / 'check-compose-local.py'))
    launcher = runpy.run_path(str(PROJECT / 'scripts' / 'world-compose'))
    environment = launcher['fresh_docker_environment']()
    docker = launcher['local_docker'](environment.copy())
    environment.update(DOCKER_BUILDKIT='0', COMPOSE_BAKE='false', MAVEN_ARGS='-o')
    for line in (PROJECT / 'scripts/compose-local/Dockerfile').read_text().splitlines():
        if line.startswith('FROM '):
            run([*docker, 'image', 'inspect', '--format', '{{.Id}}', line.split()[1]], env=environment)
    scratch = Path(tempfile.mkdtemp(prefix='m2-compose-native-'))
    stack = None
    try:
        stack = compose['Stack'](scratch, 'native', ASSETS, docker, environment, test=True, pg=True, reuse=image)
        compose['test_profile'](stack)
        installed = stack.image_id()
        if image is not None and image != installed:
            raise RuntimeError('The Compose game did not retain the selected local image.')
        (output / 'compose-image.txt').write_text(installed + '\n')
        passwords = {role: secrets.token_urlsafe(24) for role in ('first', 'second')}
        url = f'wss://127.0.0.1:{stack.game}'
        certificate = stack.profile / 'web.pem'
        for phase in ('fresh', 'reopen'):
            stage = scratch / phase
            stage.mkdir()
            for role, password in passwords.items():
                client.visit(stage, role, url, output, password, certificate)
            if phase == 'fresh':
                before = [stack.identifier(service) for service in ('db', 'game')]
                stack.run('up', '-d', '--no-build', '--pull', 'never', '--force-recreate')
                compose['wait_for'](stack.running_health, 'The recreated native test profile did not become ready.')
                if any(old == stack.identifier(service) for old, service in zip(before, ('db', 'game'))):
                    raise RuntimeError('Both Compose processes must be replaced for the cold-start probe.')
        check_images(output)
        stack.run('stop', 'game')
        frames = frame_proof(output, compose=stack)
    finally:
        if stack is not None:
            stack.run('down', '--volumes')
        shutil.rmtree(scratch)
    with tempfile.TemporaryDirectory(prefix='m2-pg-render-') as render:
        client.animals(frames, output, Path(render))


def hashes(paths, root):
    """Write standard SHA-256 manifest lines relative to their verification directory."""
    entries = []
    for path in paths:
        with path.open('rb') as binary:
            digest = hashlib.file_digest(binary, 'sha256').hexdigest()
        entries.append(f'{digest}  {path.relative_to(root).as_posix()}')
    return '\n'.join(entries) + '\n'


def stamp(output, archive):
    """Bind the photographs to the exact packaged client and keep the evidence manifest self-contained."""
    runtime = archive.parent
    files = [archive, *sorted((runtime / 'lib').glob('*.jar'))]
    (output / 'client-runtime.sha256').write_text(hashes(files, runtime))
    evidence = output / 'evidence.sha256'
    files = sorted(path for path in output.rglob('*') if path.is_file() and path != evidence)
    evidence.write_text(hashes(files, output))

def main():
    """Create a new private evidence directory outside the project checkout."""
    options = argparse.ArgumentParser(description=main.__doc__)
    options.add_argument('--out', required=True, type=Path)
    options.add_argument('--backend', choices=('both', 'h2', 'postgresql'), default='both')
    options.add_argument('--compose-image', metavar='SHA256', help='reuse an exact, previously checked local game image')
    args = options.parse_args()
    if args.compose_image is not None and (args.backend == 'h2' or not re.fullmatch('sha256:[a-f0-9]{64}', args.compose_image)):
        options.error('--compose-image requires a PostgreSQL run and an exact local image ID.')
    os.umask(0o077)
    output = args.out.resolve()
    if output.is_relative_to(PROJECT):
        options.error('Choose an output path outside the checked-out project.')
    output.mkdir()
    run([*MAVEN, '-pl', 'client,server', '-am', '-DskipTests', 'package'], log=output / 'package.log')
    client = NativeClient()
    if args.backend in ('both', 'h2'):
        check_h2(client, output / 'h2')
    if args.backend in ('both', 'postgresql'):
        check_postgres(client, output / 'postgresql', args.compose_image)
    if args.backend == 'both':
        fingerprints = [(output / label / 'world-fingerprint.txt').read_text() for label in ('h2', 'postgresql')]
        if fingerprints[0] != fingerprints[1]:
            raise RuntimeError('The ordinary frame captures came from different authored editions.')
    stamp(output, client.archive)


if __name__ == '__main__':
    main()
