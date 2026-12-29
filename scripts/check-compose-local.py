#!/usr/bin/env python3
"""Exercise private, pinned Compose processes on a local Docker daemon."""

import argparse
import base64
from contextlib import contextmanager, nullcontext
import hashlib
import html
import http.cookiejar
import json
import os
from pathlib import Path
import pty
import re
import runpy
import secrets
import select
import shutil
import socket
import ssl
import subprocess
import tempfile
import time
import urllib.parse
import urllib.request

from test_processes import stop_all


PROJECT = Path(__file__).resolve().parents[1]
WORLD = PROJECT / 'content' / 'JAdventure'
ENTRY = '/opt/jadv/game-entrypoint'
RECOVERY = '/var/lib/jadv/backup/continuity'
UUID = r'[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}'


def require(condition, message):
    """Report one failed acceptance condition without printing credential values."""
    if not condition:
        raise RuntimeError(message)


def wait_for(predicate, description, timeout=60):
    """Wait for a bounded condition with no change to the tested processes."""
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        result = predicate()
        if result:
            return result
        time.sleep(.2)
    raise RuntimeError(description)


def free_port():
    """Choose one unused loopback port for this disposable probe."""
    with socket.socket() as test:
        test.bind(('127.0.0.1', 0))
        return test.getsockname()[1]


def game_open(port, context=None, hostname='127.0.0.1'):
    """Probe the real WebSocket endpoint with or without the explicitly supplied TLS context."""
    try:
        with socket.create_connection(('127.0.0.1', port), timeout=.6) as connection:
            stream = context.wrap_socket(connection, server_hostname=hostname) if context else nullcontext(connection)
            with stream as channel:
                key = base64.b64encode(secrets.token_bytes(16))
                expected = base64.b64encode(hashlib.sha1(key + b'258EAFA5-E914-47DA-95CA-C5AB0DC85B11').digest())
                request = (f'GET /account HTTP/1.1\r\nHost: 127.0.0.1:{port}\r\n'
                           'Upgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\n'
                           f'Sec-WebSocket-Key: {key.decode()}\r\n\r\n')
                channel.sendall(request.encode())
                with channel.makefile('rb') as reply:
                    if not reply.readline(512).startswith(b'HTTP/1.1 101 '):
                        return False
                    for _ in range(32):
                        header = reply.readline(512)
                        if header in (b'', b'\r\n'):
                            break
                        name, _, value = header.partition(b':')
                        if name.lower() == b'sec-websocket-accept':
                            return value.strip() == expected
                    return False
    except OSError:
        return False

def web_open(port, certificate):
    """Probe the real web TLS listener using the one generated certificate."""
    context = ssl.create_default_context(cafile=str(certificate))
    try:
        with socket.create_connection(('127.0.0.1', port), timeout=.6) as connection:
            with context.wrap_socket(connection, server_hostname='127.0.0.1'):
                return True
    except OSError:
        return False


def terminal(command, environment, interactions=(), timeout=120):
    """Drive the same private TTY as an operator, consuming passwords without echo to the test log."""
    master, slave = pty.openpty()
    child = None
    private_output = bytearray()
    sent = 0
    try:
        child = subprocess.Popen(command, cwd=PROJECT, env=environment,
                                 stdin=slave, stdout=slave, stderr=slave)
        os.close(slave)
        slave = None
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            if select.select([master], [], [], .2)[0]:
                try:
                    fragment = os.read(master, 8192)
                except OSError:
                    break
                private_output.extend(fragment)
            if sent < len(interactions):
                label, answer = interactions[sent]
                if label.encode() in private_output:
                    os.write(master, (answer + '\n').encode())
                    sent += 1
            if child.poll() is not None:
                break
        status = child.wait(timeout=3)
        output = private_output.decode(errors='replace')
        if status != 0 or sent != len(interactions):
            details = re.sub(r'(Einmalpasswort:\s*)\S+', r'\1[redacted]', output)
            for _, answer in interactions:
                details = details.replace(answer, '[redacted]')
            raise RuntimeError('Private TTY operation failed: ' + str(command[-2]) + '\n' + details[-2500:])
        return output
    finally:
        if slave is not None:
            os.close(slave)
        stop_all(child, terminal=master)


class Operator:
    """Use the ordinary administration forms through the particular disposable TLS certificate."""

    def __init__(self, port, cert, login, password):
        """Authenticate through the actual HTTPS listener and its CSRF form."""
        context = ssl.create_default_context(cafile=str(cert))
        self.browser = urllib.request.build_opener(
            urllib.request.ProxyHandler({}), urllib.request.HTTPSHandler(context=context),
            urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
        self.base = f'https://127.0.0.1:{port}'
        self.csrf = ''
        self.request('/')
        self.request('/login', login=login, password=password)

    def request(self, path, **fields):
        """Read or submit one form without logging cookie or form contents."""
        fields = urllib.parse.urlencode(dict(fields, csrf=self.csrf)).encode() if fields else None
        with self.browser.open(self.base + path, fields, timeout=15) as result:
            page = result.read().decode()
        match = re.search(r'name="csrf" value="([^"]+)"', page)
        if match:
            self.csrf = html.unescape(match[1])
        return page

    def maintenance(self):
        """Confirm the real deployment checkpoint and return its operation UUID."""
        def proposal():
            page = self.request('/admin/operations')
            for form in re.findall(r'<form [^>]+>.*?</form>', page, flags=re.DOTALL):
                keys = dict(re.findall(r'type="hidden" name="([^"]+)" value="([^"]*)"', form))
                if keys.get('verb') == 'MAINTAIN':
                    keys.pop('csrf', None)
                    return {key: html.unescape(value) for key, value in keys.items()}
            return None

        fields = wait_for(proposal, 'No fresh operations row for the running game')
        reply = self.request('/admin/operations', action='preview', unit='DEPLOYMENT', lead='3',
                             upgrade='COMMON', reason='Private PostgreSQL Compose recovery check', **fields)
        match = re.search(r'type="hidden" name="id" value="(' + UUID + r')"', reply)
        require(match is not None, 'No confirmed maintenance preview')
        decision = match[1]
        self.request('/admin/operations', action='confirm', confirm='yes', id=decision)
        return decision


class Stack:
    """An explicitly prepared profile, its unique Compose project and optional isolated probe ports."""

    def __init__(self, scratch, name, world, docker, env, *, test=False, pg=False, slow=False, reuse=None):
        """Prepare source, profile and credentials through the normal operator entry point."""
        launcher = runpy.run_path(str(PROJECT / 'scripts' / 'world-compose'))
        self.environment = {k: v for k, v in env.items() if not k.startswith(('COMPOSE_', 'JADV_COMPOSE_'))}
        self.environment.update(JADV_COMPOSE_ROOT=str(scratch / name), COMPOSE_BAKE='false')
        self.game, self.web, self.db = free_port(), free_port(), free_port() if pg else None
        self.profile = scratch / name / ('test' if test else 'normal')
        self.password = self.profile / 'postgres-app'
        self.docker = docker
        self.files = ['-f', PROJECT / 'compose.yaml']
        if test:
            self.files.extend(['-f', PROJECT / 'compose.test.yaml'])
        self.launcher = [PROJECT / 'scripts' / 'world-compose', *(['--test'] if test else [])]
        reuse_args = ['--reuse-image', reuse] if reuse else []
        subprocess.run(self.launcher + ['prepare', '--world', world, *reuse_args,
                                        '--game-port', str(self.game), '--web-port', str(self.web)],
                       cwd=PROJECT, env=self.environment, check=True, stdout=subprocess.DEVNULL)
        self.project_name = launcher['profile_name'](self.profile.resolve(strict=True), test)
        self.overlay = None
        if pg or slow:
            self.overlay = scratch / (name + '-acceptance.json')
            db = {}
            if pg:
                db.update(ports=[f'127.0.0.1:{self.db}:5432'], networks=['backend', 'desktop'])
            if slow:
                db['entrypoint'] = ['/bin/bash', '-c', 'sleep 10; exec /opt/jadv/postgres-role boot']
            self.overlay.write_text(json.dumps({'services': {'db': db}}))

    def command(self, *args, overlay=True):
        """Use the verified local daemon, profile files and only this stack's optional overlay."""
        overlay_files = ['-f', self.overlay] if overlay and self.overlay else []
        return self.docker + ['compose', '-p', self.project_name, '--env-file', self.profile / 'compose.env',
                              *self.files, *overlay_files, *args]

    def run(self, *args, check=True, overlay=True):
        """Capture command diagnostics privately and provide a local assertion on failure."""
        outcome = subprocess.run(self.command(*args, overlay=overlay), cwd=PROJECT, env=self.environment,
                                 text=True, capture_output=True, timeout=150)
        if check:
            require(outcome.returncode == 0, 'Compose operation failed: ' + str(args[0]) + '\n' + outcome.stderr[-3000:])
        return outcome

    def image_id(self):
        """Read the exact immutable runtime image retained by this Compose profile."""
        return subprocess.check_output(self.launcher + ['image-id'], env=self.environment, text=True, cwd=PROJECT).strip()

    def waiting_for_setup(self):
        """Observe the detached gate after schema migration completed."""
        logs = self.run('logs', '--no-color', 'game').stdout
        if not self.exists('game'):
            raise RuntimeError('The setup container exited before waiting for setup.\n' + logs[-3000:])
        return 'JAdventure wartet auf Ersteinrichtung und geprüften Weltbestand.' in logs

    def identifier(self, service):
        """Read an exact daemon-owned container identifier, including a stopped service."""
        return self.run('ps', '-aq', service).stdout.strip()

    def exists(self, service):
        """Observe the process rather than a historical container name."""
        return bool(self.run('ps', '-q', service).stdout.strip())

    def running_health(self):
        """Confirm that the normal health check and both listeners all report ready."""
        value = self.run('ps', '--format', 'json', 'game').stdout.strip()
        status = json.loads(value) if value else {}
        if isinstance(status, list):
            status = status[0] if status else {}
        return status.get('Health') == 'healthy' and self.game_open() and self.web_open()

    def game_open(self):
        """Check the actual account endpoint rather than Docker's host TCP forwarder."""
        context = ssl.create_default_context(cafile=str(self.profile / 'web.pem'))
        return game_open(self.game, context)

    def web_open(self):
        """Check the TLS handshake for this provisioned profile."""
        return web_open(self.web, self.profile / 'web.pem')

    def app(self, *args, check=True):
        """Run one private diagnostic or import against the same deployment."""
        return self.run('exec', '-T', 'game', ENTRY, *args, check=check)

    def storage(self, sql):
        """Observe only a specified fixture invariant through the application database role."""
        return self.run('exec', '-T', 'db', 'bash', '-c',
                        'export PGPASSWORD="$(< /run/jadv/app-password)"; '
                        'exec psql --no-psqlrc --no-password -h 127.0.0.1 -U jadventure_app -d jadventure -At -c "$1"',
                        'compose-assert', sql).stdout.strip()

    def recovery(self, mode, admin_password=None, *, identity=None):
        """Use the image's existing offline recovery verbs with a synthetic private administrator."""
        directory = identity if mode == 'reopen' else RECOVERY
        args = ('run', '--rm', '--no-deps', 'game', 'recovery', mode, directory)
        if mode == 'verify-set':
            return self.run(*args).stdout
        prompts = [('Administratorkonto:', 'admin'), ('Passwort:', admin_password)]
        if mode == 'approve':
            prompts.append(('Geprüfte Satz-UUID:', identity))
        if mode in ('approve', 'reopen'):
            prompts.append(('Begründung:', 'Isolierte lokale Compose-Abnahme'))
        return terminal(self.command(*args), self.environment, prompts)


def game_tls(stack, *, actual_client=False):
    """Check the profile's public certificate, rejected trust alternatives and the real game greeting."""
    certificate = stack.profile / 'web.pem'
    trusted = ssl.create_default_context(cafile=str(certificate))
    require(game_open(stack.game, trusted), 'WSS rejected the enrolled profile certificate')
    require(not game_open(stack.game), 'A plaintext game WebSocket was accepted')
    require(not game_open(stack.game, ssl.create_default_context()), 'An untrusted game certificate was accepted')
    require(not game_open(stack.game, trusted, 'wrong-host.invalid'), 'The wrong certificate hostname was accepted')
    password = (stack.profile / 'web-password').read_text().strip()
    require(password and password not in stack.run('logs', '--no-color', 'game').stdout,
            'The profile keystore password appeared in game logs')
    if actual_client:
        java = Path(os.environ['JAVA_HOME']) / 'bin' / 'java' if os.environ.get('JAVA_HOME') else 'java'
        runtime = PROJECT / 'server' / 'target' / 'quarkus-app'
        classpath = os.pathsep.join(str(path) for path in (PROJECT / 'protocol' / 'target' / 'classes',
                                                           runtime / 'lib' / 'main' / '*'))
        source = PROJECT / 'server' / 'src' / 'test' / 'java' / 'org' / 'jadv' / 'server' / 'ComposeTlsProbe.java'
        result = subprocess.run([java, '--class-path', classpath, source,
                                 f'wss://127.0.0.1:{stack.game}', certificate], cwd=PROJECT,
                                env=stack.environment, text=True, capture_output=True, timeout=30)
        require(result.returncode == 0 and 'COMPOSE_WSS account-client-hello=ready' in result.stdout,
                'The actual AccountConnection did not get a verified WSS greeting.\n' + result.stderr[-3000:])
        print('COMPOSE_WSS account-client-hello=ready cleartext=denied untrusted=denied hostname=verified', flush=True)


def boot_with_negative_cases(stack, world_path):
    """Exercise a slow database and an invalid import before verified service admission."""
    stack.run('build', 'game')
    print(f'COMPOSE_WSS image={stack.image_id()}', flush=True)
    config = json.loads(stack.run('config', '--format', 'json', overlay=False).stdout)
    require(not config['services']['db'].get('ports'), 'Normal PostgreSQL was published to the host')
    require(all(port['host_ip'] == '127.0.0.1' for port in config['services']['game']['ports']),
            'Game listeners publish outside loopback')
    game_environment = config['services']['game']['environment']
    require(game_environment['QUARKUS_HTTP_SSL_PORT'] == '8787'
            and game_environment['QUARKUS_HTTP_INSECURE_REQUESTS'] == 'disabled'
            and game_environment['QUARKUS_HTTP_SSL_CERTIFICATE_KEY_STORE_FILE'] == game_environment['JADV_WEB_KEYSTORE']
            and 'QUARKUS_HTTP_SSL_CERTIFICATE_KEY_STORE_PASSWORD' not in game_environment,
            'Compose must use the private HTTPS profile certificate for WSS and disable plaintext')
    build_files = set(path.name for path in (stack.profile / 'build').iterdir())
    require(build_files == {'app', 'game-entrypoint', 'Dockerfile'}, 'Unexpected source in private build context')
    starting = subprocess.Popen(stack.command('up', '-d'), env=stack.environment, cwd=PROJECT,
                                stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    try:
        wait_for(lambda: stack.exists('db'), 'Slow database did not start')
        require(not stack.web_open() and not stack.game_open(),
                'A listener admitted a connection while the database was still starting')
        require(starting.wait(timeout=150) == 0, 'Compose did not recover from the slow database startup')
    finally:
        stop_all(starting)
    wait_for(stack.waiting_for_setup, 'The gated game did not finish schema migration')
    require(not stack.web_open() and not stack.game_open(), 'A partial world admitted a connection')
    require(stack.storage("SELECT rolname || ':' || rolsuper::text FROM pg_roles WHERE rolname=current_user") ==
            'jadventure_app:false', 'The application role is a superuser')
    require(stack.app('test-accounts', check=False).returncode != 0, 'Normal service accepted test setup')
    require(stack.app('initialize', check=False).returncode != 0, 'First administrator was created without a TTY')
    require(stack.storage('SELECT COUNT(*) FROM accounts.account') == '0', 'Unexpected account in fresh ordinary store')
    output = terminal(stack.command('exec', 'game', ENTRY, 'initialize'), stack.environment)
    initial = re.search(r'Einmalpasswort:\s*(\S+)', output)
    require(initial is not None, 'The interactive first-time password was unavailable')
    initial = initial[1]
    require(stack.app('initialize').returncode == 0, 'Repeating initialization failed')
    require(stack.app('import-world', check=False).returncode != 0, 'Invalid world candidate was admitted')
    require(stack.storage('SELECT COUNT(*) FROM game_world.world_content_head') == '0', 'An invalid package created a head')
    require(not stack.web_open() and not stack.game_open(), 'Listeners opened after a rejected world')
    shutil.copyfile(WORLD / 'World.json', world_path / 'World.json')
    stack.app('import-world')
    stack.app('check')
    wait_for(stack.running_health, 'Both main service listeners failed to become ready')
    game_tls(stack, actual_client=True)
    operator = Operator(stack.web, stack.profile / 'web.pem', 'admin', initial)
    permanent = secrets.token_urlsafe(27)
    operator.request('/password', old=initial, password=permanent)
    operator = Operator(stack.web, stack.profile / 'web.pem', 'admin', permanent)
    require('Benutzerverwaltung' in operator.request('/admin'), 'Administration did not authenticate over checked TLS')
    logs = stack.run('logs', '--no-color').stdout
    require(all(value not in logs for value in (initial, permanent, stack.password.read_text().strip()))
            and 'Einmalpasswort:' not in logs, 'A secret leaked to container output')
    require(stack.storage("SELECT COUNT(*) FROM accounts.account WHERE login LIKE 'test-%'") == '0',
            'Normal boot unexpectedly created test users')
    print('COMPOSE_BOOT slow-db gated partial invalid rejected repaired tty-admin no-secret-logs no-test-accounts', flush=True)
    return permanent


def test_profile(stack):
    """Prove the separately prepared, explicit test profile and its private access file."""
    stack.run('up', '-d')
    wait_for(stack.waiting_for_setup, 'The gated test game did not finish schema migration')
    require(not stack.game_open() and not stack.web_open(), 'Test service opened before setup')
    reject = stack.app('initialize', check=False)
    require(reject.returncode != 0, 'Test profile used the ordinary first administrator')
    stack.app('test-accounts')
    access_mode = stack.run('exec', '-T', 'game', 'stat', '-c', '%a', '/var/lib/jadv/test/access.json').stdout.strip()
    require(access_mode == '600', 'Test access file is not private')
    require(stack.storage('SELECT COUNT(*) FROM accounts.account') == '8', 'Explicit test profile did not create eight accounts')
    require(stack.storage('SELECT COUNT(*) FROM accounts.account WHERE wizard AND NOT admin') == '1',
            'The test editor has the wrong rights')
    stack.app('import-world')
    wait_for(stack.running_health, 'Explicit test profile did not become ready')
    game_tls(stack)
    print('COMPOSE_TEST separate-project ready eight-accounts one-editor access-0600', flush=True)


def transfer_backup(source, target, scratch):
    """Move the private backup as a tar stream preserving exact file bytes and container UID/GID."""
    archive = scratch / 'continuity.tar'
    old, new = source.identifier('game'), target.identifier('game')
    require(bool(old and new and old != new), 'Two different game containers are required for restore')
    with archive.open('xb') as data:
        subprocess.run(source.docker + ['cp', old + ':' + RECOVERY, '-'], stdout=data, check=True, timeout=60)
    with archive.open('rb') as data:
        subprocess.run(target.docker + ['cp', '-a', '-', new + ':/var/lib/jadv/backup'],
                       stdin=data, check=True, timeout=60)


def continuity(source, target, scratch, admin_password):
    """Run the actual game ledger handoff, container replacement and approved independent restore."""
    handoff = scratch / 'handoff'
    handoff.mkdir(mode=0o700)
    env = dict(source.environment,
               JADV_TEST_COMPOSE_HANDOFF=str(handoff),
               JADV_TEST_COMPOSE_PROFILE='normal',
               JADV_TEST_COMPOSE_SOURCE_URL=f'jdbc:postgresql://127.0.0.1:{source.db}/jadventure',
               JADV_TEST_COMPOSE_RESTORE_URL=f'jdbc:postgresql://127.0.0.1:{target.db}/jadventure',
               JADV_TEST_COMPOSE_USER='jadventure_app',
               JADV_TEST_COMPOSE_PASSWORD_FILE=str(source.password),
               JADV_TEST_COMPOSE_RESTORE_PASSWORD_FILE=str(target.password))
    source.run('stop', 'game')
    with (scratch / 'continuity-java.log').open('wb') as log:
        driver = subprocess.Popen([PROJECT / 'mvnw', '-o', '-B', '-ntp', '-pl', 'server', '-am',
                                   '-Dtest=AuthoredPostgresContinuityTest', '-Dsurefire.failIfNoSpecifiedTests=false', 'test'],
                                  cwd=PROJECT, env=env, stdout=log, stderr=subprocess.STDOUT)
        try:
            def fixture_ready():
                require(driver.poll() is None, 'Gameplay process exited before its handoff. Inspect continuity-java.log.')
                return (handoff / 'seed-ready').is_file()
            wait_for(fixture_ready, 'No persisted ordinary character, five ears and sale from gameplay driver', timeout=200)
            active, previous_db = source.identifier('game'), source.identifier('db')
            source.run('up', '-d', '--no-build', '--force-recreate')
            wait_for(source.running_health, 'Recreated Compose services did not become ready')
            require(active != source.identifier('game') and previous_db != source.identifier('db'),
                    'Both Compose containers must have been replaced')
            operator = Operator(source.web, source.profile / 'web.pem', 'admin', admin_password)
            decision = operator.maintenance()
            wait_for(lambda: not source.exists('game'), 'Prepared maintenance did not checkpoint and stop the process')
            backup = source.recovery('backup', admin_password)
            match = re.search(r'Satz (' + UUID + r')', backup)
            require(match is not None and 'Vollständig' in backup, 'The complete backup was not confirmed')
            generation = match[1]
            source.recovery('verify-set')
            require(source.image_id() == target.image_id(), 'Restore must use exactly the captured application image')
            target.run('up', '-d', '--wait', 'db')
            require(target.storage("SELECT (to_regnamespace('game_world') IS NULL)::text") == 'true',
                    'Restore target was migrated before restoring the backup')
            target.run('create', '--no-build', 'game')
            transfer_backup(source, target, scratch)
            target.recovery('verify-set')
            restore = target.recovery('restore', admin_password)
            require('Isoliert geprüft' in restore and generation in restore, 'Restored set was not isolated')
            require(not target.web_open() and not target.game_open(), 'The isolated restore admitted a connection')
            target.recovery('approve', admin_password, identity=generation)
            target.run('up', '-d', '--no-build')
            wait_for(target.running_health, 'The approved restore did not become ready')
            target.run('stop', 'game')
            source.recovery('reopen', admin_password, identity=decision)
            (handoff / 'resume-ready').touch()
            require(driver.wait(timeout=150) == 0, 'Ordinary PG continuity failed. Inspect continuity-java.log.')
            print('COMPOSE_RECOVERY both-containers-recreated exact-archive backup restored-approved distinct-store', flush=True)
        finally:
            stop_all(driver)


@contextmanager
def scratch_profile(path):
    """Make a unique private profile outside the product checkout."""
    parent = path.resolve()
    require(not parent.is_relative_to(PROJECT), 'Test output must be outside the project checkout')
    parent.mkdir(parents=True, mode=0o700, exist_ok=True)
    scratch = Path(tempfile.mkdtemp(prefix='compose44-', dir=parent))
    print(f'Evidence directory · {scratch}', flush=True)
    yield scratch


def main():
    """Run the actual private Compose acceptance. Keep diagnostics in the chosen private output."""
    options = argparse.ArgumentParser(description=main.__doc__)
    options.add_argument('--out', type=Path, required=True)
    options.add_argument('--startup-only', action='store_true', help='skip the separate gameplay handoff and recovery')
    args = options.parse_args()
    os.umask(0o077)
    launcher = runpy.run_path(str(PROJECT / 'scripts' / 'world-compose'))
    environment = launcher['fresh_docker_environment']()
    environment.update(DOCKER_BUILDKIT='0', COMPOSE_BAKE='false')
    docker = launcher['local_docker'](environment.copy())
    with scratch_profile(args.out) as scratch:
        world_path = scratch / 'authored'
        shutil.copytree(WORLD, world_path)
        manifest = world_path / 'World.json'
        invalid = json.loads(manifest.read_text())
        invalid['defaultLocale'] = False
        manifest.write_text(json.dumps(invalid))
        stacks = []
        try:
            source = Stack(scratch, 'source', world_path, docker, environment, pg=not args.startup_only, slow=True)
            stacks.append(source)
            admin = boot_with_negative_cases(source, world_path)
            test = Stack(scratch, 'test', WORLD, docker, environment, test=True, reuse=source.image_id())
            stacks.append(test)
            test_profile(test)
            if not args.startup_only:
                target = Stack(scratch, 'restore', WORLD, docker, environment, pg=True, reuse=source.image_id())
                stacks.append(target)
                continuity(source, target, scratch, admin)
        finally:
            for stack in reversed(stacks):
                stack.run('down', '--volumes', check=False)


if __name__ == '__main__':
    main()
