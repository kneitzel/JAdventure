"""JADV-38 and JADV-41. Check isolated service commands on both stores."""
import errno
import os
from pathlib import Path
import select
import subprocess
import time
from test_processes import disposable_profile, require_fresh_cluster, stop_all, terminal_process


command = ['java', '-jar', Path('server/target/quarkus-app/quarkus-run.jar').resolve()]
prompt = b'Einmalpasswort:'


def require(condition, step):
    """Report only the step, never a captured terminal or deployment secret."""
    if not condition:
        raise RuntimeError(step)


def run(settings, *args, success=True, options=()):
    """Expect a command to terminate without opening the game or printing a password."""
    result = subprocess.run(command[:1] + list(options) + command[1:] + list(args), env=settings, cwd=settings['HOME'], stdin=subprocess.DEVNULL,
                            capture_output=True, timeout=30)
    text = result.stdout + result.stderr
    require((result.returncode == 0) == success and b'Listening on:' not in text and b'JAdventure Web' not in text
            and prompt not in text and settings.get('JADV_DB_PASSWORD', 'unused-test-secret').encode() not in text,
            'unexpected command result ' + str(args))
    return text


def collect(child, master, service):
    """Consume only in memory until exit or the first game listener."""
    output = b''
    until = time.monotonic() + 30
    while time.monotonic() < until:
        if service and b'Listening on:' in output:
            require(child.poll() is None and prompt not in output and b'Spielstand ' not in output, 'service')
            return 0
        if not select.select([master], [], [], .25)[0]:
            continue
        try:
            chunk = os.read(master, 8192)
        except OSError as failure:
            if failure.errno != errno.EIO:
                raise
            chunk = b''
        if not chunk:
            require(not service and child.wait(timeout=5) == 0 and b'Listening on:' not in output
                    and b'JAdventure Web' not in output, 'setup')
            return output.count(prompt)
        output += chunk
    raise TimeoutError('server command')


def interactive(settings, *args, copies=1):
    """Start competing real terminals and count emissions without recording any secret."""
    children = []
    try:
        for _ in range(copies):
            children.append(terminal_process(command + list(args), settings, cwd=settings['HOME']))
        return sum(collect(*pair, service=not args) for pair in children)
    finally:
        try:
            stop_all(*(process for process, _ in children))
        finally:
            for _, terminal in children:
                os.close(terminal)


def exercise(root, postgres):
    """Never use inherited application settings, user files or listening addresses."""
    profile = root / 'service.conf'
    base = root / 'isolated'
    settings = dict(PATH=os.environ['PATH'], HOME=str(root), JADV_CONFIG=str(profile), JADV_DB_POOL_SIZE='12')
    if not postgres:
        local = dict(PATH=settings['PATH'], HOME=settings['HOME'], JADV_MODE='STANDALONE')
        require(b'JADV_DB_PROFILE' in run(local, success=False), 'missing profile')
        run(dict(local, JADV_MODE='DEMO'), '', success=False)
        conflict = dict(local, JADV_DB_PROFILE='h2', JADV_DB_URL='private-value')
        error = run(conflict, '--check-config', success=False)
        require(b'JADV_DB_URL' in error and b'private-value' not in error, 'profile conflict')
    lines = ['JADV_CONFIG_VERSION=1', 'JADV_MODE=STANDALONE', 'JADV_DB_POOL_SIZE=8',
             'JADV_PORT=0', 'JADV_WEB_PORT=0']
    if postgres:
        port = int(os.environ['JADV_TEST_PG_PORT'])
        password = os.environ['JADV_TEST_PG_PASSWORD']
        require_fresh_cluster(port, os.environ['JADV_TEST_PG_CLUSTER'], password)
        settings.update(JADV_DB_USER='jadv', JADV_DB_PASSWORD=password)
        lines.extend(['JADV_DB_PROFILE=postgresql', f'JADV_DB_URL=jdbc:postgresql://127.0.0.1:{port}/jadv_test'])
    else:
        lines.extend(['JADV_DB_PROFILE=h2', 'JADV_DB_PATH=' + str(base)])
    profile.write_text('\n'.join(lines), encoding='utf-8')
    text = run(dict(settings, JADV_PORT='8777'), '--check-config', options=['-Dquarkus.http.port=8779'])
    require(b'JADV_PORT=8779 (JVM)' in text, 'JVM precedence')
    text = run(settings, '--check-config')
    require(b'JADV_DB_POOL_SIZE=12 (environment)' in text and b'JADV_MODE=STANDALONE (file)' in text
            and b'JADV_GROUP_SIZE=6 (default)' in text and str(root).encode() not in text, 'sources')
    run(settings, '--check-ready', success=False)
    run(settings, success=False)
    if postgres:
        require_fresh_cluster(port, os.environ['JADV_TEST_PG_CLUSTER'], password)
        run(dict(settings, JADV_DB_URL='jdbc:postgresql://127.0.0.1:99999/db'), '--check-config', success=False)
        cluster = dict(settings, JADV_MODE='CLUSTER', JADV_ROLES='SIMULATION')
        run(cluster, '--check-config')
        run(cluster, '--migrate', success=False)
        run(cluster, '--initialize', success=False)
        run(cluster, success=False)
        require_fresh_cluster(port, os.environ['JADV_TEST_PG_CLUSTER'], password)
    else:
        require(list(root.iterdir()) == [profile], 'unexpected H2 file')
    if postgres:
        registry = dict(cluster, JADV_ROLES='REGISTRY')
        run(registry, '--migrate')
    else:
        run(settings, '--migrate')
    run(settings, '--migrate')
    run(settings, '--initialize', success=False)
    run(settings, success=False)
    require(interactive(registry if postgres else settings, '--initialize', copies=2 if postgres else 1) == 1, 'bootstrap count')
    require(interactive(settings, '--initialize') == 0, 'replacement')
    store = base.with_suffix('.mv.db')
    before = None if postgres else store.read_bytes()
    run(settings, '--check-ready')
    if not postgres:
        require(before == store.read_bytes(), 'readiness changed H2')
    interactive(settings)
    run(settings, '--check-ready')
    require(not (root / 'saves').exists(), 'unexpected demo')
    print(('PostgreSQL' if postgres else 'H2') + ' service checks passed')


if __name__ == '__main__':
    for shared in (False, True):
        with disposable_profile() as folder:
            exercise(folder, shared)
