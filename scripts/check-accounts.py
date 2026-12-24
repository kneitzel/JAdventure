# JADV-37 JADV-38 JADV-39 JADV-40 JADV-42 · P18–P20
"""Exercise the packaged JavaFX account screen using only disposable stores."""
import os
from pathlib import Path
import pty
import re
import secrets
import select
import shutil
import socket
import subprocess
import tempfile
import time
import sys
import threading

root = Path(__file__).resolve().parents[1]
os.chdir(root)


def free_port():
    with socket.socket() as probe:
        probe.bind(('127.0.0.1', 0))
        return str(probe.getsockname()[1])


def start(settings, jar='server/target/quarkus-app/quarkus-run.jar'):
    master, slave = pty.openpty()
    process = subprocess.Popen(['java', '-Dquarkus.console.color=false', '-Dquarkus.http.port=' + port,
                                '-jar', jar],
                               env=settings, stdin=slave, stdout=slave, stderr=slave)
    try:
        output = b''
        until = time.monotonic() + 30
        while b'Listening on:' not in output:
            if time.monotonic() > until or process.poll() is not None:
                raise RuntimeError('Test server did not start')
            if select.select([master], [], [], .25)[0]:
                output = (output + os.read(master, 8192))[-131072:]
        def drain(fd):
            """Discard server output until the packaged process closes its own terminal."""
            try:
                while os.read(fd, 16384):
                    pass
            except OSError:
                pass
            finally:
                os.close(fd)

        threading.Thread(target=drain, args=(os.dup(master),), daemon=True).start()
        return process, master, re.findall(rb'Einmalpasswort: (\S+)', output)
    except BaseException:
        process.terminate()
        process.wait(timeout=10)
        os.close(master)
        raise
    finally:
        os.close(slave)


def run(mode, name, password, replacement):
    profile = temp / (name+"-device" if mode=="arrival" and "JADV_TEST_FRESH" in base else name)
    profile.mkdir(exist_ok=True)
    env = dict(base, JADV_TEST_SECRET=password, JADV_TEST_NEXT=replacement,
               JAVA_TOOL_OPTIONS='-Duser.home=' + str(profile))
    subprocess.run([app / 'Contents/MacOS/JAdventure', url, mode, name],
                   check=True, env=env, timeout=150 if mode == "journey" else 60)
    if (profile / '.jadventure/servers.txt').read_text().splitlines() != [url]:
        raise AssertionError('Unexpected server history')


def missing_peer():
    """Trigger the original group assertion while the 3D window is still rendering."""
    profile = temp/'missing-peer'
    profile.mkdir()
    env = dict(base, JADV_TEST_SECRET=users['Robin'], JADV_TEST_NEXT='', JADV_TEST_SYNC=str(temp),
               JAVA_TOOL_OPTIONS='-Duser.home=' + str(profile) + ' -XX:ErrorFile=' + str(profile/'hs_err_pid%p.log'))
    result = subprocess.run([app / 'Contents/MacOS/JAdventure', url, 'group', 'Robin'],
                            env=env, cwd=profile, capture_output=True, timeout=55)
    output = result.stdout + result.stderr
    reports = list(profile.glob('hs_err_pid*.log'))
    if reports or b'fatal error has been detected' in output:
        # Keep raw VM reports and private inputs inside the disposable profile.
        data = output + b''.join(report.read_bytes() for report in reports)
        markers = (b'AssertionError: group size', b'SIGSEGV', b'objc_msgSend', b'libglass.dylib',
                   b'QuartzCore', b'Before exit entered', b'VM operation: Exit')
        raise AssertionError('Native crash during group failure ' +
                             ', '.join(tag.decode() for tag in markers if tag in data))
    if result.returncode != 1 or b'AssertionError: group size' not in output:
        raise AssertionError('Expected the missing group assertion, exit ' + str(result.returncode))
    if b'JavaFX stopped after test failure' not in output:
        raise AssertionError('No orderly JavaFX shutdown after group failure')
    print('OK: group size assertion, JavaFX stopped and exit 1')


def group_checks():
    """Exercise overlapping actors in two independent copies of the packaged client."""
    children = []
    crowd = None
    try:
        if '--crowd' in sys.argv:
            cp = os.pathsep.join((str(app / 'Contents/app/*'), str(root / 'client/target/test-classes')))
            crowd = subprocess.Popen(['java', '-cp', cp, 'org.jadv.client.CrowdCheck', url],
                                     env=dict(base, JADV_TEST_SYNC=str(temp)))
            until = time.monotonic() + 240
            while not (temp / 'crowd.ready').exists():
                if time.monotonic() > until or crowd.poll() is not None:
                    raise RuntimeError('Crowd setup failed')
                time.sleep(.1)
        for name in ('Robin', 'Mira'):
            profile = temp / ('group-' + name)
            profile.mkdir()
            env = dict(base, JADV_TEST_SECRET=users[name], JADV_TEST_NEXT='', JADV_TEST_SYNC=str(temp),
                       JAVA_TOOL_OPTIONS='-Duser.home=' + str(profile))
            children.append(subprocess.Popen([app / 'Contents/MacOS/JAdventure', url, 'group', name], env=env))
        deadline = time.monotonic() + 150
        exits = [child.wait(timeout=max(0, deadline - time.monotonic())) for child in children]
        if any(exits):
            raise RuntimeError('Group check failed, exit codes ' + str(exits))
        if '--exchange' in sys.argv:
            if not all((temp / (name + '.exchange')).exists() for name in ('Robin','Mira')):
                raise AssertionError('Missing trade acknowledgement')
            print('OK: simultaneous exchange profiles', flush=True)
            return
        if not all((temp / (name + '.split')).exists() for name in ('Robin', 'Mira')):
            raise AssertionError('Missing split')
        winners = list(temp.glob('*.winner'))
        if len(winners) != 1 or len(list(temp.glob('*.race'))) != 2 or (temp / 'Robin.race').read_text() != (temp / 'Mira.race').read_text():
            raise AssertionError('Expected exactly one shield winner')
        print('One shield winner', flush=True)
        if crowd:
            (temp / 'empty').touch()
            if crowd.wait(timeout=85):
                raise RuntimeError('Vacancy check failed')
    finally:
        if crowd and crowd.poll() is None:
            crowd.terminate()
            crowd.wait(timeout=10)
        for child in children:
            if child.poll() is None:
                child.terminate()
                child.wait(timeout=10)


def session_checks():
    """Cut the actual TCP stream and coordinate two launched clients with Chromium."""
    children = []

    def launch(mode, address=url):
        profile = temp / ('client-' + mode)
        profile.mkdir(exist_ok=True)
        env = dict(base, JADV_TEST_SECRET=users['Robin'], JADV_TEST_NEXT='', JADV_TEST_SYNC=str(temp),
                   JAVA_TOOL_OPTIONS='-Duser.home=' + str(profile))
        child = subprocess.Popen([app / 'Contents/MacOS/JAdventure', address, mode, 'Robin'], env=env)
        children.append(child)
        if mode != 'blocked':
            until = time.monotonic() + 20
            while not (temp / mode).is_file():
                if time.monotonic() > until or child.poll() is not None:
                    raise RuntimeError('Client did not sign in: ' + mode)
                time.sleep(.05)
        return child

    def finish(child):
        if child.wait(timeout=55):
            raise RuntimeError('Session assertion failed')

    def browser(mode):
        env = dict(base, JADV_TEST_ADMIN=users['admin'], JADV_TEST_ROBIN=users['Robin'], JADV_TEST_WEB=web)
        subprocess.run(['node', 'scripts/check-sessions.cjs', mode], env=env, check=True, timeout=30)

    def cut(mode):
        with socket.socket() as listener:
            listener.bind(('127.0.0.1', 0))
            listener.listen()
            listener.settimeout(15)
            ready = threading.Event()
            disconnect = threading.Event()

            def forward():
                for attempt in range(2 if mode == 'resume' else 1):
                    with listener.accept()[0] as incoming, socket.create_connection(('127.0.0.1',int(port))) as target:
                        while attempt or not disconnect.is_set():
                            for peer in select.select([incoming, target], [], [], .05)[0]:
                                data = peer.recv(8192)
                                if not data:
                                    return
                                (incoming if peer is target else target).sendall(data)
                    ready.set()

            worker = threading.Thread(target=forward, daemon=True)
            worker.start()
            child = launch(mode, 'ws://127.0.0.1:' + str(listener.getsockname()[1]))
            disconnect.set()
            if not ready.wait(3):
                raise RuntimeError('Disconnect failed')
            if mode == 'deadline':
                listener.close()
            finish(child)
            worker.join(timeout=3)
            if worker.is_alive():
                raise RuntimeError('Relay still active')

    try:
        cut('resume')
        previous = launch('hold')
        current = launch('take')
        finish(previous)
        browser('end')
        finish(current)
        cut('deadline')
        active = launch('suspend')
        browser('block')
        finish(active)
        for _ in range(2):
            finish(launch('blocked'))
    finally:
        for child in children:
            if child.poll() is None:
                child.terminate()
                child.wait(timeout=10)


with tempfile.TemporaryDirectory(prefix='jadv-ui-', dir='/tmp') as tmp:
    temp = Path(tmp)
    base = {k:v for k,v in os.environ.items() if not k.startswith(('JADV_DB_', 'JADV_WEB_', 'JADV_TEST_', 'JADV_ACCOUNT_LEVEL'))}
    app = temp / 'JAdventure.app'
    shutil.copytree('client/target/app/JAdventure.app', app, symlinks=True)
    conf = app / 'Contents/app/JAdventure.cfg'
    conf.write_text(conf.read_text().replace('app.mainclass=org.jadv.client.Launcher',
        'app.mainclass=org.jadv.client.AccountCheck\napp.classpath=' + str(root / 'client/target/test-classes')))
    if '--login-errors' in sys.argv:
        # Keep a port reserved without a listener. No user service can receive a credential.
        with socket.socket() as offline:
            offline.bind(('127.0.0.1',0))
            url = 'ws://127.0.0.1:' + str(offline.getsockname()[1])
            env = dict(base, JAVA_TOOL_OPTIONS='-Duser.home=' + str(temp), JADV_TEST_SECRET=secrets.token_urlsafe(24))
            subprocess.run([app / 'Contents/MacOS/JAdventure', url, 'errors', 'Test'], env=env, check=True, timeout=18)
            if (temp / '.jadventure/servers.txt').exists():
                raise AssertionError('Failed endpoint remembered')
        sys.exit(0)
    port = free_port()
    url = 'ws://127.0.0.1:' + port
    web = free_port()
    settings = dict(base, JADV_DB_PROFILE='h2', JADV_DB_PATH=str(temp / 'accounts'), JADV_WEB_PORT=web)
    if '--load' in sys.argv:
        from load_series import series
        series(temp,app,base,settings,start,url,web)
        sys.exit(0)
    if '--postgres' in sys.argv:
        pg_port = int(os.environ['JADV_TEST_PG_PORT'])
        marker = os.environ['JADV_TEST_PG_CLUSTER']
        if not marker.isdecimal() or not 1 <= pg_port <= 65535:
            raise ValueError('Temporary cluster required')
        actual = subprocess.check_output(
            ['psql', '-XAtw', '-h', '127.0.0.1', '-p', str(pg_port), '-U', 'jadv', '-d', 'jadv_test',
             '-c', 'SELECT system_identifier FROM pg_control_system()'],
            env=dict(PATH=os.environ['PATH'], PGPASSWORD=os.environ['JADV_TEST_PG_PASSWORD']),
            timeout=10, text=True).strip()
        if actual != marker:
            raise ValueError('Temporary cluster differs')
        settings = dict(base, JADV_DB_PROFILE='postgresql', JADV_WEB_PORT=web,
                        JADV_DB_URL=f'jdbc:postgresql://127.0.0.1:{pg_port}/jadv_test',
                        JADV_DB_USER='jadv', JADV_DB_PASSWORD=os.environ['JADV_TEST_PG_PASSWORD'])
    if '--recovery' in sys.argv or '--logins' in sys.argv:
        from recovery_check import check
        check(temp,settings,start,url,web,logins='--logins' in sys.argv)
        sys.exit(0)
    if '--rpg-load' in sys.argv:
        from load_series import series
        counts = (10,) if '--smoke' in sys.argv else (10, 50, 100)
        series(temp, app, base, settings, start, url, web, counts, ('indexed',), True)
        sys.exit(0)
    if '--frontier' in sys.argv:
        settings['JADV_ACCOUNT_LEVEL'] = 'grenzland'
        base['JADV_TEST_FRONTIER'] = 'yes'
    users = {name: secrets.token_urlsafe(24) for name in ('admin','Robin','Mira')}
    if '--studio' in sys.argv:
        if '--frontier' not in sys.argv:
            raise SystemExit('--studio requires --frontier')
        if '--wizard' not in sys.argv:
            sys.argv.append('--wizard')
        base['JADV_TEST_STUDIO']='yes'
        users={'admin':users['admin']}
    camera_password = secrets.token_urlsafe(24)
    for first in (True, False):
        server, terminal, shown = start(settings)
        try:
            if len(shown) != int(first):
                raise AssertionError('Incorrect bootstrap count')
            if '--market' in sys.argv or '--exchange' in sys.argv:
                base['JADV_TEST_MARKET']='yes'
                for name in ('Robin','Mira'):
                    run('new', name, secrets.token_urlsafe(24), users[name])
                if '--exchange' in sys.argv:
                    base['JADV_TEST_EXCHANGE']='yes'
                    group_checks()
                print('OK: isolated market profiles')
                sys.exit(0)
            if '--classes' in sys.argv:
                base['JADV_TEST_CLASSES']='yes'
                for name in ('Robin','Mira'):
                    run('new', name, secrets.token_urlsafe(24), users[name])
                print('OK: isolated class profiles')
                sys.exit(0)
            if '--group-failure' in sys.argv:
                run('new', 'Robin', secrets.token_urlsafe(24), users['Robin'])
                missing_peer()
                break
            for name, password in users.items():
                if first:
                    run('admin' if name == 'admin' else 'new', name,
                        shown[0].decode() if name == 'admin' else secrets.token_urlsafe(24), password)
                else:
                    run('return', name, password, '')
            if first and '--frontier' in sys.argv:
                cp = os.pathsep.join((str(app / 'Contents/app/*'), str(root / 'client/target/test-classes')))
                subprocess.run(['java', '-cp', cp, 'org.jadv.client.CameraCheck', url],
                               env=dict(base, JADV_TEST_SECRET=camera_password), check=True, timeout=30)
                if '--wizard' in sys.argv:
                    base['JADV_TEST_SURFACE']='yes'
                    base['JADV_TEST_SYNC'] = str(temp)
                    env = dict(base, JADV_TEST_ADMIN=users['admin'], JADV_TEST_WEB=web)
                    browser = subprocess.Popen(['node', 'scripts/check-sessions.cjs', 'wizard'], env=env)
                    try:
                        run('wizard', 'Camera', camera_password, '')
                        if browser.wait(timeout=10):
                            raise RuntimeError('Wizard role test failed')
                    finally:
                        del base['JADV_TEST_SYNC']
                        if browser.poll() is None:
                            browser.terminate()
                            try:
                                browser.wait(timeout=10)
                            except subprocess.TimeoutExpired:
                                browser.kill()
                                browser.wait(timeout=5)
                if '--studio' in sys.argv:
                    print('OK: privileged studio with grant and revocation')
                    sys.exit(0)
                run('journey', 'Camera', camera_password, '')
            if not first and '--frontier' in sys.argv:
                run('arrival', 'Camera', camera_password, '')
                base['JADV_TEST_FRESH'] = 'yes'
                run('arrival', 'Camera', camera_password, '')
                del base['JADV_TEST_FRESH']
            if first and '--stop' in sys.argv:
                from test_operator import Operator
                operator = Operator(web, 'admin', users['admin'])
                metrics = operator.metrics()
                print(metrics)
                if 'Spieler 0' not in metrics or 'Instanzen 1' not in metrics:
                    raise RuntimeError('Inconsistent counters')
                operator.stop()
                if server.wait(timeout=20):
                    raise RuntimeError('Server failed to stop')
            if not first:
                group_checks()
            if not first and '--sessions' in sys.argv:
                session_checks()
        finally:
            server.terminate()
            server.wait(timeout=15)
            os.close(terminal)
    if '--group-failure' not in sys.argv:
        print('OK: isolated account profiles, restart, server history')
