"""Exercise the actual game entry point with two synthetic players in a private local world."""
from contextlib import ExitStack
import os
from pathlib import Path
import runpy
import subprocess
import tempfile
import time

from demo_server import check_test_environment, test_server, server_environment
from test_processes import stop_all

ROOT = Path(__file__).resolve().parents[1]
TARGET = ROOT / 'client/target'


def pair(scenario, save, game, cp):
    """Run a bounded check, retaining only this run's test files for local diagnosis."""
    folder = save / scenario
    folder.mkdir()
    with test_server(save) as url, ExitStack() as stack:
        children = []
        try:
            names = (scenario[5:],) if scenario.startswith('solo-') else ('Robin', 'Mira')
            for name in names:
                home = folder / (name + '-home')
                home.mkdir()
                log = stack.enter_context((folder / (name + '.log')).open('wb'))
                cmd = game['command'](cp, str(home), ['--check-start'])
                cmd[-2:] = ['org.jadv.client.PlayCheck', url, name, str(folder), scenario]
                children.append(subprocess.Popen(cmd, cwd=home, stdout=log, stderr=subprocess.STDOUT,
                                                 env=dict(server_environment(), HOME=str(home))))
            deadline = time.monotonic() + 120
            while any(child.poll() is None for child in children):
                if any(child.returncode for child in children) or time.monotonic() > deadline:
                    break
                time.sleep(.1)
            for name, child in zip(names, children):
                log = (folder / (name + '.log')).read_text(errors='replace')
                if child.poll() != 0 or f'PLAY_OK {name} {scenario}' not in log.splitlines():
                    for report in sorted(folder.glob('*.log')):
                        print(report.read_text(errors='replace')[-1600:])
                    raise SystemExit('Spielprüfung fehlgeschlagen: ' + scenario)
            if scenario == 'race':
                first, second = [(folder / name).read_text().split() for name in ('Robin', 'Mira')]
                if first[0] != second[0] or {first[1], second[1]} != {'true', 'false'}:
                    raise SystemExit('Keine eindeutige Schildvergabe')
            print('PLAY_OK', scenario, flush=True)
        finally:
            stop_all(*children)


def main():
    """Preserve the selected example and use a separate save for the contested shield."""
    check_test_environment()
    game = runpy.run_path(str(ROOT / 'scripts/start-game.py'))
    cp = str(TARGET / 'test-classes') + os.pathsep + game['prepare'](include_server=True)
    dest = Path(tempfile.mkdtemp(prefix='play-', dir=TARGET))
    print('Nachweise in', dest, flush=True)
    level = os.getenv('JADV_TEST_LEVEL')
    if level:
        if level not in ('gesperrt', 'frei', 'hof', 'verlies'):
            raise SystemExit('JADV_TEST_LEVEL=gesperrt, frei, hof oder verlies')
        pair(level, dest, game, cp)
    elif os.getenv('JADV_TEST_RESPAWN') == '1':
        pair('respawn', dest, game, cp)
    else:
        for name in ('Robin', 'Mira'):
            solo = dest / name
            solo.mkdir()
            pair('solo-' + name, solo, game, cp)
        pair('meadow', dest, game, cp)
        pair('restart', dest, game, cp)
        other = dest / 'contest'
        other.mkdir()
        pair('race', other, game, cp)


if __name__ == '__main__':
    main()
