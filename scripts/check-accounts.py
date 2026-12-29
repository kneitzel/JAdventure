"""Check isolated account servers independently of the desktop UI."""
import argparse
import json
import os
from pathlib import Path
import re
import runpy
import secrets
import shutil
import select
import socket
import subprocess
import time
from test_processes import stop_all, disposable_profile, require_fresh_cluster, terminal_process, drain_terminal

root = Path(__file__).resolve().parents[1]
os.chdir(root)


def free_port():
    with socket.socket() as probe:
        probe.bind(('127.0.0.1', 0))
        return str(probe.getsockname()[1])


def start(settings, jar='server/target/quarkus-app/quarkus-run.jar', *, bootstrap=False):
    command = ['java', '-Dquarkus.console.color=false', '-Dquarkus.http.port=' + settings.get('JADV_PORT',port), '-jar', jar]
    process, master = terminal_process(command, settings)
    try:
        output = b''
        until = time.monotonic() + 30
        while b'Listening on:' not in output or (bootstrap and not re.search(rb'Einmalpasswort: (\S+)[\r\n]', output)):
            if time.monotonic() > until or process.poll() is not None:
                raise RuntimeError('Test server did not start')
            if select.select([master], [], [], .25)[0]:
                output = (output + os.read(master, 8192))[-131072:]
        drain_terminal(master)
        return process, master, re.findall(rb'Einmalpasswort: (\S+)', output)
    except BaseException:
        stop_all(process, terminal=master)
        raise


def revoke_game(driver, profile, administrator):
    """Wait for exactly one restored game and revoke it through the real administration form."""
    deadline = time.monotonic() + 70
    while not (profile / 'revoke-ready').exists():
        if driver.poll() is not None:
            return False
        if time.monotonic() >= deadline:
            raise TimeoutError('No revocation target')
        time.sleep(.1)
    page = administrator.request('/admin')
    targets = re.findall(r'name="id" value="([a-f0-9-]+)">\s*<span>Spiel</span>', page)
    if len(targets) != 1:
        raise AssertionError('Expected exactly one active game')
    administrator.request('/admin/end', id=targets[0])
    return True


def check_characters(administrator):
    """Check all accounts, including the empty administrator, with no active or paused visits."""
    page = administrator.request('/admin')
    rows = {}
    for article in re.findall(r'<article>(.*?)</article>', page, re.S):
        owner = re.search(r'<h2>(.*?)</h2>', article)[1]
        if owner in rows:
            raise AssertionError('Repeated account in administration')
        heroes = article.split('<h3>Figuren</h3>')[1].split('<h3>Sitzungen</h3>')[0]
        rows[owner] = sorted(re.findall(r'<p>(.*?)</p>', heroes))
    if rows != {'admin': ['Keine Figuren'], 'Robin': [f'Falk{i} · Mensch' for i in range(1, 6)],
                'Mira': ['Luna1 · Mensch']}:
        raise AssertionError('Unexpected administrator character lists')
    # Deleting offline possessions can load an instance without creating a visit.
    metrics = administrator.metrics()
    if 'Spieler 0 Pausiert 0' not in metrics or 'Aufenthalte 0' not in metrics:
        raise AssertionError('Unexpected world visit')


def session_checks(temp, port, web, check):
    """Run the game account controller against one disposable H2 store across a clean restart."""
    from recovery_check import fresh_h2
    from test_operator import Operator

    profile = temp / 'client'
    profile.mkdir()
    settings = fresh_h2(temp, dict(PATH=os.environ['PATH'], HOME=str(temp), JADV_DB_PROFILE='h2',
                                   JADV_DB_PATH=str(temp / 'accounts'), JADV_PORT=port, JADV_WEB_PORT=web,
                                   JAVA_TOOL_OPTIONS='-Duser.home=' + str(temp)))
    target = root / 'client/target'
    archive, = target.glob('client-[0-9]*.jar')
    cp = os.pathsep.join(map(str, (target / 'test-classes', archive, target / 'lib/*')))
    command = ['java', '-Djava.awt.headless=true', '-Duser.home=' + str(profile), '-Djadventure.check.home=' + str(profile),
               '-cp', cp, f'org.jadv.client.{check}', port]
    passwords = {'JADV_TEST_' + name: secrets.token_urlsafe(24) for name in ('ADMIN', 'ROBIN', 'MIRA', 'OLD')}
    for phase in ('create', 'return'):
        server, terminal, shown = start(settings, bootstrap=phase == 'create')
        driver = None
        try:
            env = dict(passwords, PATH=os.environ['PATH'], HOME=str(profile))
            revoke = phase == 'return' and check in ('AccountCheck', 'ClientStateCheck')
            if phase == 'create':
                if len(shown) != 1:
                    raise AssertionError('Expected one initial password')
                env['JADV_TEST_INITIAL'] = shown[0].decode()
            elif shown:
                raise AssertionError('Unexpected account bootstrap on restart')
            if revoke:
                browser = Operator(web, 'Robin', passwords['JADV_TEST_ROBIN'])
            driver = subprocess.Popen([*command, phase], cwd=profile, env=env,
                                      stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
            administrator = Operator(web, 'admin', passwords['JADV_TEST_ADMIN']) if revoke else None
            revoked = administrator and revoke_game(driver, profile, administrator)
            output, _ = driver.communicate(timeout=25 if administrator else 90)
            if any(value.encode() in output for key, value in env.items() if key.startswith('JADV_TEST_')):
                raise AssertionError('Account diagnostics disclosed a password')
            if driver.returncode:
                # Never forward server messages, credentials or raw JVM reports.
                frames = re.findall(rb'(?:Account|Character|ClientState)Check\.java:\d+', output)
                raise AssertionError(f'{check} {phase} failed at {frames}')
            if (profile / '.jadventure/servers.txt').read_text().splitlines() != ['ws://127.0.0.1:' + port]:
                raise AssertionError('Expected only the verified address in the history')
            if revoke and '<h1>Robin</h1>' not in browser.request('/'):
                raise AssertionError('Game access invalidated the independent web session')
            if revoke and not revoked:
                raise AssertionError('No administrative revocation')
            administrator = administrator or Operator(web, 'admin', passwords['JADV_TEST_ADMIN'])
            if check == 'CharacterCheck':
                check_characters(administrator)
            administrator.stop()
            if server.wait(timeout=20):
                raise RuntimeError('Controlled stop failed')
        finally:
            stop_all(driver, server, terminal=terminal, grace=15)
    if check == 'CharacterCheck':
        print('OK: H2 character ownership, classes, limits, deletion, takeover, recovery, restart and administration')
        return
    if check == 'ClientStateCheck':
        print('OK: H2 world entry, idle observer, private receipts, reconnect, character switch, restart and revocation')
        return
    print('OK: H2 account access, password changes, history, restart, takeover, web session, recovery and expiry')


def wizard_flag(driver, profile, administrator, allowed):
    """Wait for the game to reach the next role boundary, then use the real admin form."""
    signal = profile / ('wizard-grant' if allowed else 'wizard-revoke')
    deadline = time.monotonic() + 35
    while not signal.exists():
        if driver.poll() is not None:
            return
        if time.monotonic() >= deadline:
            raise TimeoutError('No wizard test window')
        time.sleep(.05)
    page = administrator.request('/admin')
    article = re.search(r'<article>\s*<h2>Robin</h2>(.*?)</article>', page, re.S)
    if not article or article[1].count('<span>Spiel</span>') != 1:
        raise AssertionError('Expected exactly one wizard game connection')
    fields = dict(re.findall(r'name="(id|authority)" value="([a-f0-9-]+)"', article[1].split('</form>')[0]),
                  active='on')
    if allowed:
        fields['wizard'] = 'on'
    administrator.request('/admin/flags', **fields)


def window_check(temp, url, roles, check, secret=None, administrator=None, *, extra_env=None):
    """Drive the account window with one missing partner or two complete visits."""
    game = runpy.run_path(str(root / 'scripts/start-game.py'))
    cp = str(root / 'client/target/test-classes') + os.pathsep + game['prepare']()
    children = []
    failures = []
    try:
        for role in roles:
            profile = temp / (role + '-home')
            profile.mkdir()
            command = game['command'](cp, str(profile), ['--check-start'])
            command[-2:] = ['org.jadv.client.' + check, url, str(temp), role]
            password = secret if secret is not None else secrets.token_urlsafe(24)
            environment = dict(PATH=os.environ['PATH'], HOME=str(profile), JADV_TEST_SECRET=password)
            if extra_env:
                environment.update(extra_env)
            child = subprocess.Popen(command, cwd=profile, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                     env=environment)
            children.append((role, child, password))
        for role, child, secret in children:
            if administrator is not None:
                wizard_flag(child, temp, administrator, True)
                wizard_flag(child, temp, administrator, False)
            timeout = 240 if check == 'M1NativeCheck' else (150 if check in (
                'TradeCheck', 'WorkshopCheck', 'StoryCheck', 'AdventureCheck', 'CourtyardCheck') else 90)
            output, _ = child.communicate(timeout=timeout)
            if secret.encode() in output or any(marker in output for marker in
                                                (b'SIGSEGV', b'objc_msgSend', b'EXCEPTION_ACCESS_VIOLATION')):
                raise AssertionError('Unsafe desktop result')
            lines = output.splitlines()
            for line in lines:
                if check == 'M1NativeCheck' and re.fullmatch(rb'M1_NATIVE [a-z]+ [a-z-]+', line):
                    print(line.decode('ascii'), flush=True)
            failed = [line for line in lines if line.startswith(b'WINDOW_FAILURE ')]
            expected = [b'WINDOW_FAILURE group size'] if role == 'alone' else []
            if (child.returncode != int(role == 'alone') or failed != expected
                    or lines.count(b'WINDOW_CLOSED') != 1 or lines.count(b'WINDOW_OK') != int(role != 'alone')):
                steps = [line for line in failed if re.fullmatch(rb'WINDOW_FAILURE [A-Za-z ]{1,32}', line)]
                failures.append(f'{role}, exit {child.returncode}, failed steps {steps}')
        if failures:
            raise AssertionError('Window checks failed: ' + '; '.join(failures))
    finally:
        stop_all(*(child for _, child, _ in children))
    if check == 'RewardCheck':
        print('OK: return after saved death, private claims and collection once')
        return
    if check == 'M1NativeCheck':
        return
    if check == 'CareerCheck':
        print('OK: five classes, growth, training, restored path and private skill grants')
        return
    if check == 'TradeCheck':
        print('OK: two windows, price refusal, purchase, exact sale and buyback, revised exchange and transfer')
        return
    if check == 'WizardWindowCheck':
        print('OK: grant, separate SDL map, independent focus, studio definition and discard, terrain draft and revocation')
        return
    if check == 'WorkshopCheck':
        print('OK: independent smith offers, training, cancelled and completed gathering, restored history')
        return
    if check == 'CourtyardCheck':
        print('OK: native account courtyard, two distinct forms, shared key and stage, personal flowers and loot')
        return
    if check == 'AdventureCheck':
        print('OK: native village letter, training, gathering, forge, dragon victory and restored completion')
        return
    if check == 'StoryCheck':
        print('OK: two windows, shared discovery, private branches, daily partial delivery and return')
        return
    if check == 'JourneyCheck':
        print('OK: real portal in both directions and private inventory')
        return
    if check == 'WeaponCheck':
        print('OK: missed dagger strike and in-combat change to bow')
        return
    if check == 'CombatCheck':
        print('OK: two windows, personal resources, interruption, healing, block, private result and landing')
        return
    print('OK: group size, jME closed, exit 1' if roles == ('alone',)
          else 'OK: two windows, invitation, acceptance, pin, follow, live chat, jME closed twice', flush=True)


def authored_h2(temp, url, settings, name):
    """Prepare a private H2 file with the bundled authored world and the packaged server."""
    database = temp / name
    server_jar = root / 'server/target/quarkus-app/quarkus-run.jar'
    config = dict(settings, JADV_MODE='STANDALONE', JADV_ACCOUNT_LEVEL='jadventure',
                  JADV_PORT=url.rsplit(':', 1)[1], JADV_WEB_HOST='127.0.0.1',
                  JADV_DB_PATH=str(database))
    java = Path(os.environ['JAVA_HOME']) / 'bin/java' if os.getenv('JAVA_HOME') else 'java'
    if isinstance(java, Path):
        config['PATH'] = str(java.parent) + os.pathsep + config['PATH']
    for argument in ('--migrate', '--initialize', '--import-world=' + str(root / 'content/JAdventure'), '--check-ready'):
        command = [java, '-Duser.home=' + str(temp), '-jar', server_jar, argument]
        setup, terminal = terminal_process(command, config, cwd=temp)
        try:
            drain_terminal(terminal)
            status = setup.wait(timeout=45)
        finally:
            stop_all(setup, terminal=terminal)
        if status:
            raise RuntimeError('Authored server preparation failed at ' + argument.split('=')[0])
    if not database.with_suffix('.mv.db').is_file():
        raise RuntimeError('Fresh H2 file missing')
    return config


def m1_native(temp, url, settings, evidence):
    """Use a fresh authored H2 file, then reopen it with ordinary accounts in the actual desktop game."""
    evidence = evidence.resolve()
    evidence.mkdir(mode=0o700)
    config = authored_h2(temp, url, settings, 'm1-world')
    passwords = {role: secrets.token_urlsafe(24) for role in ('first', 'second')}
    for phase in ('fresh', 'reopen'):
        stage = temp / phase
        stage.mkdir()
        server, terminal, _ = start(config)
        try:
            for role, password in passwords.items():
                window_check(stage, url, (role,), 'M1NativeCheck', secret=password, extra_env={
                    'JADV_TEST_M1_STAGE': phase, 'JADV_TEST_M1_EVIDENCE': str(evidence)})
        finally:
            stop_all(server, terminal=terminal, grace=15)
    print('OK: authored H2, native Alderwell and Clayspear, saved quest pins and local offers', flush=True)



def world_release_window(temp, url, web, settings, evidence):
    """Exercise the complete native authoring route on a fresh packaged H2 server."""
    from test_operator import Operator
    evidence = evidence.resolve()
    evidence.mkdir(mode=0o700)
    store = temp / 'authoring-accounts'
    store.mkdir(mode=0o700)
    desktop = temp / 'authoring-desktop'
    desktop.mkdir(mode=0o700)
    game = runpy.run_path(str(root / 'scripts/start-game.py'))
    classpath = str(root / 'client/target/test-classes') + os.pathsep + game['prepare']()
    server_jar = root / 'server/target/quarkus-app/quarkus-run.jar'
    config = dict(settings, JADV_MODE='STANDALONE', JADV_LOCAL_TEST='1', JADV_ACCOUNT_LEVEL='jadventure',
                  JADV_PORT=url.rsplit(':', 1)[1], JADV_WEB_HOST='127.0.0.1', JADV_DB_PATH=str(store / 'world'))
    java = str(Path(os.environ['JAVA_HOME']) / 'bin/java') if os.getenv('JAVA_HOME') else 'java'
    for argument in ('--prepare-local-test=' + str(store), '--import-world=' + str(root / 'content/JAdventure')):
        build, setup_terminal = terminal_process([java, '-Duser.home=' + str(store), '-Dquarkus.http.host=127.0.0.1',
                                                 '-jar', server_jar, argument], config, cwd=store)
        try:
            drain_terminal(setup_terminal)
            if build.wait(timeout=90):
                raise RuntimeError('World release test preparation failed at ' + argument.split('=')[0])
        finally:
            stop_all(build, terminal=setup_terminal)
    access = store / 'access.json'
    secrets_by_account = {entry['name']: entry['password'] for entry in json.loads(access.read_text())}
    server, terminal, shown = start(config)
    child = None
    try:
        if shown:
            raise AssertionError('The test world already has its private administrator')
        administrator = Operator(web, 'test-admin', secrets_by_account['test-admin'])
        authoring_role(administrator, 'test-player-2', True)
        print(f'P204 native game={config["JADV_PORT"]} web={web} PTY H2', flush=True)
        command = game['command'](classpath, str(desktop), ['--check-start'])
        command[-2:] = ['org.jadv.client.WizardWorldWindowCheck', url, str(desktop), 'first']
        environment = dict(PATH=os.environ['PATH'], HOME=str(desktop), JADV_WORLD_ACCESS=str(access))
        with (temp / 'authoring-native.log').open('wb') as log:
            child = subprocess.Popen(command, cwd=desktop, stdout=log, stderr=subprocess.STDOUT, env=environment)
            deadline = time.monotonic() + 420
            while child.poll() is None and not (desktop / 'revoke').exists():
                if time.monotonic() >= deadline:
                    raise TimeoutError('No native world preview to withdraw')
                time.sleep(.1)
            if child.poll() is None:
                authoring_role(administrator, 'test-editor', False)
            result = child.wait(timeout=45)
        output = (temp / 'authoring-native.log').read_bytes()
        if any(secret.encode() in output for secret in secrets_by_account.values()):
            raise AssertionError('Private credentials in world release window output')
        for row in output.splitlines():
            if row.startswith((b'NATIVE_WORLD ', b'WINDOW_FAILURE ')):
                print(row.decode(errors='replace'), flush=True)
        if result or b'WINDOW_OK' not in output or b'WINDOW_CLOSED' not in output:
            raise AssertionError('Native world release window check failed')
        for filename in ('world-conflict.png', 'world-confirm.png', 'world-status.png', 'world-file-error.png'):
            shutil.copyfile(desktop / filename, evidence / filename)
    finally:
        stop_all(child, server, terminal=terminal, grace=15)


def authoring_role(administrator, name, allowed):
    """Use the real administration form for the independent author and for live withdrawal."""
    page = administrator.request('/admin')
    match = re.search(r'<article>\s*<h2>' + re.escape(name) + r'</h2>(.*?)</article>', page, re.S)
    if not match:
        raise AssertionError('World release test account missing')
    fields = dict(re.findall(r'name="(id|authority)" value="([a-f0-9-]+)"', match[1].split('</form>')[0]), active='on')
    if allowed:
        fields['wizard'] = 'on'
    administrator.request('/admin/flags', **fields)


def group_hunt(temp, url, settings, evidence):
    """Capture five private hunt replies through ordinary client connections in the bundled world."""
    evidence = evidence.resolve()
    evidence.mkdir(mode=0o700)
    config = authored_h2(temp, url, settings, 'group-hunt')
    profile = temp / 'group-client'
    profile.mkdir()
    target = root / 'client/target'
    archive, = target.glob('client-[0-9]*.jar')
    cp = os.pathsep.join(map(str, (target / 'test-classes', archive, target / 'lib/*')))
    command = ['java', '-Djava.awt.headless=true', '-Duser.home=' + str(profile),
               '-Djadventure.check.home=' + str(profile), '-cp', cp, 'org.jadv.client.GroupHuntCheck',
               url.rsplit(':', 1)[1], str(evidence)]
    server, terminal, shown = start(config)
    try:
        if shown:
            raise AssertionError('Prepared H2 store must already have an initial administrator')
        subprocess.run(command, cwd=profile, env=dict(PATH=config['PATH'], HOME=str(profile)),
                       check=True, timeout=300)
    finally:
        stop_all(server, terminal=terminal, grace=15)

    edition=temp/'group-export'
    server_jar=root/'server/target/quarkus-app/quarkus-run.jar'
    subprocess.run(['java','-Duser.home='+str(profile),'-jar',server_jar,'--export-world='+str(edition)],
                   cwd=profile,env=config,stdout=subprocess.DEVNULL,check=True,timeout=30)
    fingerprint=json.loads((edition/'Manifest.json').read_text())['fingerprint']
    (evidence/'edition.txt').write_text(fingerprint+'\n')


def fixture_check(temp, url, settings, subject, fixture_marker, roles):
    """Populate a new disposable H2 store and drive the specified native clients."""
    profile = temp / {'Reward': 'jadv-rewards', 'Career': 'jadv-career-classes', 'Adventure': 'jadv-adventure-path',
                      'Courtyard': 'jadv-courtyard-fixture'}[subject]
    profile.mkdir()
    target = root / 'server/target'
    archives = sorted((target / 'quarkus-app/app').glob('server-*.jar'))
    if len(archives) != 1:
        raise AssertionError('Expected one packaged test server')
    classpath = os.pathsep.join(map(str, (target / 'test-classes', archives[0],
                                        target / 'quarkus-app/lib/main/*', target / 'quarkus-app/lib/boot/*')))
    secret = secrets.token_urlsafe(24)
    launcher = ['java', '-cp', classpath, 'org.jadv.server.' + subject + 'Fixture']
    if subject == 'Courtyard':
        launcher.append(str(root / 'docs/examples/hofanlage.json'))
    fixture = subprocess.run(launcher,
                             cwd=profile, env=dict(PATH=os.environ['PATH'], HOME=str(profile), JADV_TEST_SECRET=secret),
                             stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=40)
    if fixture.returncode or secret.encode() in fixture.stdout or fixture_marker not in fixture.stdout.splitlines():
        raise AssertionError('Desktop fixture failed')
    server, terminal, shown = start(dict(settings, JADV_DB_PATH=str(profile / 'accounts')))
    try:
        if shown:
            raise AssertionError('Desktop fixture must supply the initial accounts')
        window_check(temp, url, roles, subject + 'Check', secret)
    finally:
        stop_all(server, terminal=terminal, grace=15)


def counter_check(temp, url, web, settings):
    """Reuse the original purchase identities across one isolated server restart."""
    from test_operator import Operator
    from test_processes import seed_store

    profile = temp / 'counter-requests'
    profile.mkdir()
    secret = secrets.token_urlsafe(24)
    if settings['JADV_DB_PROFILE'] == 'h2':
        settings = dict(settings, JADV_DB_PATH=str(temp / 'seed'))
    seed_store(temp, settings, secret, counters=True)
    target = root / 'client/target'
    archive, = target.glob('client-[0-9]*.jar')
    cp = os.pathsep.join(map(str, (target / 'test-classes', archive, target / 'lib/*')))
    for phase, marker in (('buy', b'COUNTER_BOUGHT'), ('read', b'COUNTER_RECOVERED')):
        server, terminal, shown = start(settings)
        try:
            if shown:
                raise AssertionError('Expected existing fixture accounts')
            command = ['java', '-Djava.awt.headless=true', '-Duser.home=' + str(profile),
                       '-cp', cp, 'org.jadv.client.CounterCheck', url, phase]
            driver = subprocess.run(command, cwd=profile, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                    env=dict(PATH=os.environ['PATH'], HOME=str(profile), JADV_TEST_COUNTER_SECRET=secret),
                                    timeout=60)
            if driver.returncode or secret.encode() in driver.stdout or marker not in driver.stdout.splitlines():
                frames = re.findall(rb'CounterCheck\.java:\d+', driver.stdout)
                reason = re.findall(rb'COUNTER_REJECTED (?:preview|contact|busy|other|replacement|replay)', driver.stdout)
                raise AssertionError(f'Counter check {phase} failed at {frames} {reason}')
            Operator(web, 'LoadAdmin', secret).stop()
            if server.wait(timeout=20):
                raise AssertionError('Counter server failed to stop')
        finally:
            stop_all(server, terminal=terminal, grace=15)
    print('OK: one last sword, two original receipt keys, exact balances and personal buyback after restart')


parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
parser.add_argument('--postgres', action='store_true', help='use the temporary check-database cluster')
mode = parser.add_mutually_exclusive_group(required=True)
mode.add_argument('--recovery', action='store_true', help='exercise process failure and offline restore')
mode.add_argument('--logins', action='store_true', help='exercise concurrent browser and game sign-ins')
mode.add_argument('--sessions', dest='controller', action='store_const', const='AccountCheck',
                  help='exercise account access, takeover and recovery on H2')
mode.add_argument('--characters', dest='controller', action='store_const', const='CharacterCheck',
                  help='exercise character selection and restart on H2')
mode.add_argument('--visits', dest='controller', action='store_const', const='ClientStateCheck',
                  help='exercise personal world updates and recovery on H2')
mode.add_argument('--counter', action='store_true', help='race two paid counters and reconcile after restart')
mode.add_argument('--workshop', action='store_true', help='check personal smith offers and work in two native windows')
mode.add_argument('--adventure', action='store_true', help='check the continuous P125 account route in one native window')
mode.add_argument('--courtyard', action='store_true', help='check the P162 courtyard in two native H2 windows')
mode.add_argument('--group-hunt', type=Path, metavar='NEW_EVIDENCE_DIRECTORY',
                  help='capture ordinary group hunt replies over separate WebSockets on H2')
mode.add_argument('--m1-native', type=Path, metavar='NEW_EVIDENCE_DIRECTORY',
                  help='check both authored settlements in native H2 visits and retain PNGs')
mode.add_argument('--story', action='store_true', help='check personal stories in two native H2 windows')
mode.add_argument('--wizard-window', action='store_true', help='check the separate wizard window on H2')
mode.add_argument('--world-release-window', type=Path, metavar='NEW_EVIDENCE_DIRECTORY',
                  help='check the native authored world exchange and retain PNGs')
mode.add_argument('--travel', action='store_true', help='check the two local crossings in a real window')
mode.add_argument('--trade', action='store_true', help='check merchant and direct trade in two windows on H2')
mode.add_argument('--career', action='store_true', help='check class development and abilities in one real window on H2')
mode.add_argument('--rewards', action='store_true', help='check recovery and private rewards in two native windows')
mode.add_argument('--weapons', action='store_true', help='check weapon change in one real window on H2')
mode.add_argument('--combat', action='store_true', help='check two real combat windows on H2')
mode.add_argument('--social', action='store_true', help='check group failure and two real account windows on H2')
mode.add_argument('--frontier', action='store_true', help='verify the personal map over the game protocol')
mode.add_argument('--stop', action='store_true', help='change the initial password and stop through the web forms')
args = parser.parse_args()
if args.postgres and (args.controller or args.social or args.combat or args.weapons or args.career or args.rewards
                      or args.trade or args.travel or args.workshop or args.story or args.adventure or args.courtyard
                      or args.wizard_window or args.world_release_window or args.m1_native or args.group_hunt):
    parser.error('game controller checks require the disposable H2 store')

with disposable_profile() as temp:
    base = {k:v for k,v in os.environ.items() if not k.startswith('JADV_')}
    port = free_port()
    url = 'ws://127.0.0.1:' + port
    web = free_port()
    settings = dict(base, JADV_DB_PROFILE='h2', JADV_DB_PATH=str(temp / 'accounts'), JADV_WEB_PORT=web)
    if args.postgres:
        pg_port = int(os.environ['JADV_TEST_PG_PORT'])
        marker = os.environ['JADV_TEST_PG_CLUSTER']
        if not marker.isdecimal() or not 1 <= pg_port <= 65535:
            raise ValueError('Temporary cluster required')
        require_fresh_cluster(pg_port, marker, os.environ['JADV_TEST_PG_PASSWORD'])
        settings = dict(base, JADV_DB_PROFILE='postgresql', JADV_WEB_PORT=web,
                        JADV_DB_URL=f'jdbc:postgresql://127.0.0.1:{pg_port}/jadv_test',
                        JADV_DB_USER='jadv', JADV_DB_PASSWORD=os.environ['JADV_TEST_PG_PASSWORD'])
    if args.wizard_window:
        from test_operator import Operator
        server, terminal, shown = start(settings, bootstrap=True)
        try:
            initial, = shown
            administrator = Operator(web, 'admin', initial.decode())
            administrator.request('/password', old=initial.decode(), password=secrets.token_urlsafe(24))
            window_check(temp, url, ('first',), 'WizardWindowCheck', administrator=administrator)
        finally:
            stop_all(server, terminal=terminal, grace=15)
    elif args.world_release_window:
        world_release_window(temp, url, web, settings, args.world_release_window)
    elif args.counter:
        counter_check(temp, url, web, settings)
    elif args.career:
        fixture_check(temp, url, settings, 'Career', b'CAREER_FIXTURE_OK', ('first',))
    elif args.adventure:
        fixture_check(temp, url, settings, 'Adventure', b'ADVENTURE_FIXTURE_OK', ('first',))
    elif args.courtyard:
        fixture_check(temp, url, settings, 'Courtyard', b'COURTYARD_FIXTURE_OK', ('first', 'second'))
    elif args.group_hunt:
        group_hunt(temp, url, settings, args.group_hunt)
    elif args.m1_native:
        m1_native(temp, url, settings, args.m1_native)
    elif args.rewards:
        fixture_check(temp, url, settings, 'Reward', b'REWARD_FIXTURE_OK', ('first', 'second'))
    elif args.social or args.combat or args.weapons or args.trade or args.travel or args.workshop or args.story:
        check = ('StoryCheck' if args.story else 'WorkshopCheck' if args.workshop else 'JourneyCheck' if args.travel else 'TradeCheck' if args.trade else 'WeaponCheck' if args.weapons
                 else 'CombatCheck' if args.combat else 'SocialCheck')
        visits = [('first',)] if args.weapons or args.travel else ([('alone',)] if args.social else []) + [('first', 'second')]
        for roles in visits:
            endpoint = free_port()
            config = dict(settings, JADV_PORT=endpoint, JADV_WEB_PORT=free_port(),
                          JADV_DB_PATH=str(temp / ('accounts-' + roles[0])))
            server, terminal, shown = start(config, bootstrap=True)
            try:
                if len(shown) != 1:
                    raise AssertionError('Incorrect bootstrap count')
                window_check(temp, 'ws://127.0.0.1:' + endpoint, roles, check)
            finally:
                stop_all(server, terminal=terminal, grace=15)
    elif args.controller:
        session_checks(temp, port, web, args.controller)
    elif args.recovery or args.logins:
        from recovery_check import check
        check(temp, settings, start, url, web, logins=args.logins)
    else:
        if args.frontier:
            settings['JADV_ACCOUNT_LEVEL'] = 'grenzland'
        server, terminal, shown = start(settings, bootstrap=True)
        try:
            if len(shown) != 1:
                raise AssertionError('Incorrect bootstrap count')
            if args.frontier:
                target = root / 'client/target'
                archive, = target.glob('client-[0-9]*.jar')
                cp = os.pathsep.join(map(str, (target / 'test-classes', archive, target / 'lib/*')))
                password = secrets.token_urlsafe(24)
                for phase in ('journey', 'device'):
                    profile = temp / phase
                    profile.mkdir()
                    command = ['java', '-Djava.awt.headless=true', '-Duser.home=' + str(profile),
                               '-Djadventure.check.home=' + str(profile), '-cp', cp,
                               'org.jadv.client.CameraCheck', url, phase]
                    subprocess.run(command, cwd=profile, env=dict(PATH=base['PATH'], HOME=str(profile),
                                   JADV_TEST_SECRET=password), check=True, timeout=75)
            else:
                from test_operator import Operator
                initial = shown[0].decode()
                operator = Operator(web, 'admin', initial)
                operator.request('/password', old=initial, password=secrets.token_urlsafe(24))
                # A web-only sign-in never activates the meadow.
                metrics = operator.metrics()
                if 'Spieler 0' not in metrics or 'Instanzen 0' not in metrics:
                    raise RuntimeError('Inconsistent counters')
                operator.stop()
                if server.wait(timeout=20):
                    raise RuntimeError('Server failed to stop')
                print('OK: web administration, counters and controlled stop')
        finally:
            stop_all(server, terminal=terminal, grace=15)
