"""One loopback DEMO process per launch, with a separate entry point for disposable checks."""
from contextlib import contextmanager
import os
from pathlib import Path
import re
import subprocess
import time

from test_processes import stop_all

ROOT = Path(__file__).resolve().parents[1]
SERVER = ROOT / 'server/target/quarkus-app/quarkus-run.jar'
EXAMPLES = ROOT / 'docs/examples'


def check_test_environment():
    """Reject inherited account settings before a test creates files or starts Java."""
    if 'JADV_MODE' in os.environ or account_settings():
        raise SystemExit('Demo requires an environment without JADV_DB_*, JADV_ACCOUNT_LEVEL, JADV_CONFIG or JADV_MODE')


def account_settings():
    """These inputs could open an account store instead of the local meadow."""
    return any(key.startswith('JADV_DB_') or key in ('JADV_ACCOUNT_LEVEL', 'JADV_CONFIG')
               for key in os.environ)


def server_environment():
    """In particular, _JAVA_OPTIONS must not redirect an example to a real save."""
    return {key: value for key, value in os.environ.items()
            if key not in ('JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS')}


def settings(directory, example=None):
    """Keep normal saves across launches and give each example its own disposable world."""
    if account_settings() or os.getenv('JADV_MODE', 'DEMO') != 'DEMO':
        raise RuntimeError('Für die Wiese JADV_DB_*, JADV_ACCOUNT_LEVEL und JADV_CONFIG entfernen und DEMO wählen.')
    env = dict(server_environment(), JADV_MODE='DEMO')
    if example:
        env['JADV_SAVE'] = str(directory / 'save')
        for key in ('JADV_SPAWNS', 'JADV_WORLD', 'JADV_LEVEL', 'JADV_QUEST_PREVIEW'):
            env.pop(key, None)
        if example == 'nachschub':
            env.update(JADV_SPAWNS=str(EXAMPLES / 'spawns.json'), JADV_PORT=os.getenv('JADV_PORT') or '8877')
        else:
            env.update(JADV_WORLD=str(EXAMPLES / 'muehlenweg.json'), JADV_LEVEL=example,
                       JADV_PORT=os.getenv('JADV_PORT') or '8878')
    else:
        env.update(JADV_SAVE=os.getenv('JADV_SAVE') or 'saves', JADV_PORT=os.getenv('JADV_PORT') or '8787')
    return env


class DemoServer:
    """Observe our own process, never an unrelated service already listening on the requested port."""

    def __init__(self, directory, env, jar=SERVER):
        self.log = directory / 'server.log'
        self.port = env['JADV_PORT']
        self.deadline = time.monotonic() + 15
        java = Path(os.environ['JAVA_HOME']) / 'bin/java' if os.getenv('JAVA_HOME') else 'java'
        command = [java, '-Dquarkus.console.color=false', '-Dquarkus.http.host=127.0.0.1',
                   '-Dquarkus.http.port=' + self.port, '-Djadv.save=' + env['JADV_SAVE'], '-jar', jar]
        with self.log.open('wb') as log:
            self.process = subprocess.Popen(command, cwd=ROOT, env=env, stdout=log, stderr=subprocess.STDOUT)

    def address(self):
        """Return None during startup, then the bound endpoint or a user-visible error."""
        stopped = self.process.poll() is not None
        output = self.log.read_text(errors='replace')
        if stopped:
            if 'in use by another process' in output or 'Address already in use' in output:
                raise RuntimeError(f'Port {self.port} belegt. JADV_PORT ändern oder mit --server beitreten.')
            if 'Spielstand wird bereits verwendet' in output:
                raise RuntimeError('Spielstand belegt. Andere Wiese schließen oder mit --server beitreten.')
            raise RuntimeError('Wiese konnte nicht starten. Spielstand, Level und JADV_PORT prüfen.')
        ready = re.search(r'\[io\.quarkus\].* Listening on: http://127\.0\.0\.1:(\d+)\b', output)
        if ready:
            return 'ws://127.0.0.1:' + ready[1]
        if time.monotonic() >= self.deadline:
            raise RuntimeError('Zeitlimit beim Start der Wiese überschritten.')
        return None


@contextmanager
def test_server(dest):
    """Use only the test overrides and an isolated save, also across a restart in the same profile."""
    check_test_environment()
    dest = Path(dest).resolve()
    env = {key: value for key, value in server_environment().items()
           if not key.startswith(('JADV_', 'QUARKUS_'))}
    env.update(JADV_MODE='DEMO', JADV_PORT=os.getenv('JADV_TEST_PORT') or '18787', JADV_SAVE=str(dest / 'save'))
    if os.getenv('JADV_TEST_RESPAWN') == '1':
        env['JADV_SPAWNS'] = str(EXAMPLES / 'spawns.json')
    if level := os.getenv('JADV_TEST_LEVEL'):
        example = 'hofanlage.json' if level in ('hof', 'verlies') else 'muehlenweg.json'
        env.update(JADV_WORLD=str(EXAMPLES / example), JADV_LEVEL=level)
        if level == 'verlies':
            env['JADV_QUEST_PREVIEW'] = 'Robin=blumenweg:sammeln'
    jar = Path(os.getenv('JADV_TEST_SERVER') or SERVER.parent) / SERVER.name
    server = DemoServer(dest, env, jar)
    try:
        while not (url := server.address()):
            time.sleep(.1)
        yield url
    finally:
        stop_all(server.process)
