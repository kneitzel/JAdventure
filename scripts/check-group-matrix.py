#!/usr/bin/env python3
"""Compare the authored ordinary group hunts in isolated H2 and PostgreSQL services."""

import argparse
import json
import os
from pathlib import Path
import runpy
import socket
import ssl
import subprocess
import tempfile

PROJECT = Path(__file__).resolve().parents[1]
TOOLS = PROJECT / 'scripts'
COMPOSE = runpy.run_path(str(TOOLS / 'check-compose-local.py'))


def secure_game_ready(stack):
    """Check the listener over TLS using only the prepared public certificate."""
    context = ssl.create_default_context(cafile=str(stack.profile/'web.pem'))
    try:
        with socket.create_connection(('127.0.0.1', stack.game), timeout=1) as stream:
            with context.wrap_socket(stream, server_hostname='127.0.0.1'):
                return stack.web_open()
    except OSError:
        return False


def postgres(proof, reuse):
    """Boot a fresh, private Compose store and use the same six normal WebSocket clients."""
    environment = dict(os.environ)
    environment.pop('BUILDKIT_HOST', None)
    environment.pop('BUILDX_BUILDER', None)
    environment.update(DOCKER_BUILDKIT='0', COMPOSE_BAKE='false')
    docker = runpy.run_path(str(TOOLS / 'world-compose'))['local_docker'](environment)
    require, wait = COMPOSE['require'], COMPOSE['wait_for']
    stack = COMPOSE['Stack'](proof, 'postgres', COMPOSE['WORLD'], docker, environment, reuse=reuse)
    try:
        boot = ('up', '-d', '--no-build') if reuse else ('up', '-d')
        stack.run(*boot)
        wait(stack.waiting_for_setup, 'PostgreSQL Compose schema was not prepared')
        reply = COMPOSE['terminal'](stack.command('exec', 'game', COMPOSE['ENTRY'], 'initialize'), stack.environment)
        require('Einmalpasswort:' in reply, 'No private normal-profile first administrator')
        stack.app('import-world')
        wait(lambda: secure_game_ready(stack), 'PostgreSQL WSS and HTTPS listeners did not become ready', timeout=150)
        folder = proof / 'postgres-wire'
        folder.mkdir(mode=0o700)
        profile = proof / 'postgres-client'
        profile.mkdir(mode=0o700)
        target = PROJECT / 'client/target'
        archive, = target.glob('client-[0-9]*.jar')
        path = os.pathsep.join(map(str, (target / 'test-classes', archive, target / 'lib/*')))
        java = Path(os.environ['JAVA_HOME']) / 'bin/java' if os.getenv('JAVA_HOME') else 'java'
        subprocess.run([java, '-Djava.awt.headless=true', '-Duser.home='+str(profile),
                        '-Djadventure.check.home='+str(profile), '-cp', path, 'org.jadv.client.GroupHuntCheck',
                        str(stack.game), folder, stack.profile/'web.pem'], cwd=profile, check=True, timeout=300)
        destination = '/var/lib/jadv/group-export'
        stack.app('server', '--export-world='+destination)
        packet = stack.run('exec','-T','game','cat',destination+'/Manifest.json').stdout
        (folder/'edition.txt').write_text(json.loads(packet)['fingerprint']+'\n')
        return folder
    finally:
        stack.run('down', '--volumes', check=False)


def main():
    """Compare semantic receipts while retaining actual independent quest rolls separately."""
    parser = argparse.ArgumentParser(description=main.__doc__)
    parser.add_argument('--out', type=Path, required=True)
    parser.add_argument('--reuse-image', metavar='SHA256')
    parsed = parser.parse_args()
    os.umask(0o077)
    parent = parsed.out.resolve()
    if parent.is_relative_to(PROJECT):
        raise ValueError('The test evidence directory must be outside the product checkout.')
    parent.mkdir(parents=True, mode=0o700, exist_ok=True)
    proof = Path(tempfile.mkdtemp(prefix='group-m2-', dir=parent))
    print(f'Evidence directory · {proof}', flush=True)
    h2 = proof / 'h2-wire'
    subprocess.run([os.environ.get('PYTHON', 'python3'), '-B', TOOLS/'check-accounts.py',
                    '--group-hunt', h2], cwd=PROJECT, check=True)
    pg = postgres(proof, parsed.reuse_image)
    compare = COMPOSE['require']
    edition = (h2/'edition.txt').read_text()
    compare(edition == (pg/'edition.txt').read_text(), 'The authoritative editions differ')
    compare((h2/'relations.tsv').read_bytes() == (pg/'relations.tsv').read_bytes(),
            'The normalized personal award, claim and receipt relations differ')
    print(f'GROUP_HUNT_MATRIX edition={edition.strip()} H2=5+4 PostgreSQL=5+4 '
          'private-relations=equal independent-rolls=retained', flush=True)


if __name__ == '__main__':
    main()
