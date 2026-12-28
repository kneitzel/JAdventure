"""Start the private desktop game with a checked class path and isolated native libraries."""
import os
from pathlib import Path
import signal
import subprocess
import sys
import time

from demo_server import DemoServer, SERVER, settings
from test_processes import disposable_profile, stop_all

ROOT = Path(__file__).resolve().parents[1]
TARGET = ROOT / 'client/target'


def prepare(*, include_server=False):
    """Build on first use and verify the whole runtime before starting any player."""
    if os.pathsep in str(ROOT):
        sys.exit('Ungültiges Trennzeichen im Projektpfad.')
    first_build = not (TARGET / 'lib').exists()
    if first_build or (include_server and not SERVER.is_file()):
        # Rebuilding only the server would leave the client with old shared JARs.
        modules = 'client,server' if include_server else 'client'
        subprocess.run([sys.executable, 'scripts/check-rights.py', 'inputs'], check=True)
        wrapper = ROOT / ('mvnw.cmd' if os.name == 'nt' else 'mvnw')
        subprocess.run([wrapper, '-B', '-ntp', '-Dquarkus.analytics.disabled=true',
                        '-DskipTests', '-pl', modules, '-am', *(['clean'] if first_build else []),
                        'package'], check=True)
    subprocess.run([sys.executable, 'scripts/check-rights.py', 'runtime'], check=True)
    archive, = TARGET.glob('client-[0-9]*.jar')
    return os.pathsep.join(map(str, [archive, *sorted((TARGET / 'lib').iterdir())]))


def command(cp, work, options, pair_directory=None, *, test_home=None, demo_directory=None):
    """Use a separate directory per JVM, and a disposable profile for automatic checks."""
    java = Path(os.environ['JAVA_HOME']) / 'bin/java' if os.getenv('JAVA_HOME') else 'java'
    args = [java, '--enable-native-access=ALL-UNNAMED', '-Djava.awt.headless=true',
            '-Dorg.lwjgl.system.allocator=system', '-Djava.io.tmpdir=' + work,
            '-Dorg.lwjgl.system.SharedLibraryExtractPath=' + work]
    if sys.platform == 'darwin':
        args.append('-XstartOnFirstThread')
    if pair_directory is not None:
        args.append('-Djadventure.pair.directory=' + str(pair_directory))
    if demo_directory is not None:
        args.append('-Djadventure.demo.directory=' + str(demo_directory))
    if '--check-start' in options:
        home = str(test_home or work)
        args.extend(['-Duser.home=' + home, '-Djadventure.check.home=' + home])
    return [*args, '-cp', cp, 'org.jadv.client.Launcher', *options]


def publish(path, message):
    """Both players see only complete UTF-8 responses."""
    temporary = path.with_suffix('.tmp')
    temporary.write_text(message, encoding='utf-8')
    temporary.replace(path)


def supervise(children, directory, example):
    """Keep the one requested server alive until both players have left."""
    server = None
    ready = False
    result = 0
    try:
        while True:
            exits = [child.poll() for child in children]
            if any(exits):
                result = result or next(code for code in exits if code)
                if not ready and directory is not None:
                    return result
            if None not in exits:
                return result
            if directory is not None:
                try:
                    if server is None and (directory / 'request').is_file():
                        env = settings(directory, example)
                        server = DemoServer(directory, env)
                        print('Lokale Wiese · Spielstand', env['JADV_SAVE'], flush=True)
                    if server and not ready and (url := server.address()):
                        print(url, '· Zum Beenden alle Spielfenster schließen.', flush=True)
                        publish(directory / 'ready', url)
                        ready = True
                    if ready and server.process.poll() is not None:
                        (directory / 'ready').unlink(missing_ok=True)
                        raise RuntimeError('Wiese wurde beendet. Spiel neu starten.')
                except (OSError, RuntimeError) as failure:
                    message = str(failure) if isinstance(failure, RuntimeError) else 'Wiese konnte nicht starten.'
                    print(message, file=sys.stderr)
                    publish(directory / 'failed', message)
                    if server:
                        stop_all(server.process)
                        server = None
                    directory = None
                    result = result or 1
            time.sleep(.1)
    finally:
        if server:
            stop_all(server.process)


def launch(options):
    """Run the same game in one or two processes and propagate startup and exit failures."""
    example = None
    if options[:1] == ['--two']:
        options = options[1:]
        if len(options) == 1 and options[0] in ('--example=nachschub', '--example=frei', '--example=gesperrt'):
            example = options.pop().split('=')[1]
        if any(arg != '--check-start' and not arg.startswith('--server=') for arg in options):
            sys.exit('Zu zweit.command [--check-start] [--server=ADRESSE]')
        players = [['--meadow', '--player=' + name, '--pair=true', *options] for name in ('Robin', 'Mira')]
    else:
        players = [options]
    check = '--check-start' in options
    local = not check and not any(arg.startswith('--server=') for arg in options)
    cp = prepare(include_server=True) if local else prepare()
    with disposable_profile(parent=None) as profile:
        children = []
        demo = profile.resolve() if local else None
        try:
            for player in players:
                folder = profile / str(len(children))
                folder.mkdir()
                work = str(folder)
                args = command(cp, work, player, profile if len(players) == 2 else None, demo_directory=demo)
                child = subprocess.Popen(args, cwd=work, text=True, errors='replace',
                                         stdout=subprocess.PIPE if check else None)
                children.append(child)
            if not check:
                return supervise(children, demo, example)
            for child in children:
                output, _ = child.communicate(timeout=40)
                print(output, end='')
                if child.returncode:
                    return child.returncode
                markers = [line for line in output.splitlines() if line in ('START_OK', 'START_CLOSED')]
                if markers != ['START_OK', 'START_CLOSED']:
                    sys.exit('Start oder geordnetes Ende nicht bestätigt.')
        finally:
            stop_all(*children)
    return 0


def interrupted(number, frame):
    """Run the normal cleanup before exiting when the terminal closes."""
    raise SystemExit(128 + number)


if __name__ == '__main__':
    os.chdir(ROOT)
    signal.signal(signal.SIGTERM, interrupted)
    if hasattr(signal, 'SIGHUP'):
        signal.signal(signal.SIGHUP, interrupted)
    try:
        sys.exit(launch(sys.argv[1:]))
    except subprocess.TimeoutExpired:
        sys.exit('Zeitlimit beim Spielstart überschritten.')
    except subprocess.CalledProcessError as error:
        sys.exit(error.returncode)
