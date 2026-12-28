"""JADV-06, 17, 20, 25, 29, 133. Exercise the packaged server in disposable worlds."""
import json
import os
from pathlib import Path
import runpy
import socket
import time
import unittest
from unittest.mock import Mock, patch

from demo_server import check_test_environment, settings, test_server
from test_processes import disposable_profile

game = runpy.run_path(str(Path(__file__).with_name('start-game.py')))


class Demo(unittest.TestCase):
    def setUp(self):
        check_test_environment()
        clean = {key: value for key, value in os.environ.items() if not key.startswith(('JADV_', 'QUARKUS_'))}
        self.enterContext(patch.dict(os.environ, dict(clean, JADV_TEST_PORT='0'), clear=True))
        self.directory = self.enterContext(disposable_profile(parent=None)).resolve()

    def pending(self, folder):
        """Close the simulated window on the first response and bound a missing response."""
        deadline = time.monotonic() + 20

        def poll():
            if time.monotonic() > deadline:
                self.fail('No startup response')
            if (folder / 'ready').exists() or (folder / 'failed').exists():
                return 0
            return None

        return Mock(poll=poll)

    def test_account_guard(self):
        for key in ('JADV_DB_PROFILE', 'JADV_DB_URL', 'JADV_ACCOUNT_LEVEL', 'JADV_CONFIG', 'JADV_MODE'):
            with self.subTest(key=key), patch.dict(os.environ, {key: ''}), patch('subprocess.Popen') as start:
                with self.assertRaises(RuntimeError):
                    settings(self.directory)
                with self.assertRaises(SystemExit), test_server(self.directory):
                    self.fail('Opened an account store')
                start.assert_not_called()
        self.assertEqual([], list(self.directory.iterdir()))

    def test_options(self):
        launch = game['launch']
        cases = [([], 1, True), (['--two'], 2, True), (['--two', '--check-start'], 2, False),
                 (['--server=ws://localhost:9000'], 1, False), (['--two', '--server=ws://localhost:9000'], 2, False)]
        for options, count, local in cases:
            with self.subTest(options=options), patch.dict(launch.__globals__, prepare=Mock(return_value='cp')), \
                    patch('subprocess.Popen') as start, patch('sys.stdout'):
                start.return_value.poll.return_value = start.return_value.returncode = 0
                start.return_value.communicate.return_value = ('START_OK\nSTART_CLOSED\n', None)
                self.assertEqual(0, launch(options))
                self.assertEqual(count, start.call_count)
                args = [call.args[0] for call in start.call_args_list]
                properties = [s for row in args for s in row if str(s).startswith('-Djadventure.demo.directory=')]
                self.assertEqual(count if local else 0, len(properties))
                if local:
                    self.assertEqual(1, len(set(properties)))
                    self.assertTrue(Path(properties[0].split('=', 1)[1]).is_absolute())
                if count == 2:
                    self.assertIn('--player=Robin', args[0])
                    self.assertIn('--player=Mira', args[1])

    def test_delayed_pair(self):
        """Close Robin first. Mira can still use the same server and its lock until she leaves."""
        folder = self.directory
        save = folder / 'save'
        ready = folder / 'ready'
        calls = 0

        def mira():
            nonlocal calls
            calls += 1
            if calls == 2:
                self.assertFalse(save.exists())
                (folder / 'request').touch()
            if (folder / 'failed').exists() or calls > 200:
                self.fail('No shared server')
            if ready.exists():
                self.assertRegex(ready.read_text(), r'^ws://127\.0\.0\.1:[1-9]\d*$')
                return 0
            return None

        robin = Mock()
        robin.poll.side_effect = lambda: 0 if calls >= 3 else None
        with patch.dict(os.environ, JADV_PORT='0', JADV_SAVE=str(save)):
            self.assertEqual(0, game['supervise']([robin, Mock(poll=mira)], folder, None))
        self.assertEqual(0, robin.poll())
        state = save / 'drachenwiese.json'
        identity = json.loads(state.read_text())['id']
        with test_server(folder):
            self.assertEqual(identity, json.loads(state.read_text())['id'])

    def test_failed_player(self):
        """Mira fails first. Robin can still reach the server until his own later failure."""
        folder = self.directory
        (folder / 'request').touch()
        ready = folder / 'ready'
        deadline = time.monotonic() + 20
        checks = 0

        def robin():
            nonlocal checks
            if (folder / 'failed').exists() or time.monotonic() > deadline:
                self.fail('No shared server')
            if not ready.exists():
                return None
            checks += 1
            if checks == 1:
                return None
            port = int(ready.read_text().rsplit(':', 1)[1])
            with socket.create_connection(('127.0.0.1', port), timeout=2):
                return 8

        mira = Mock()
        mira.poll.side_effect = lambda: 4 if ready.exists() else None
        first = Mock(poll=robin)
        with patch.dict(os.environ, JADV_PORT='0', JADV_SAVE=str(folder / 'save')):
            self.assertEqual(4, game['supervise']([first, mira], folder, None))
        self.assertEqual(2, checks)

    def test_external_pair(self):
        """An explicit server has no local ready marker. Wait for the surviving window."""
        launch = game['launch']
        robin, mira = Mock(), Mock()
        robin.poll.return_value = 4
        mira.poll.side_effect = [None, None, 0, 0]
        with patch.dict(launch.__globals__, prepare=Mock(return_value='cp')), patch(
                'subprocess.Popen', side_effect=[robin, mira]):
            self.assertEqual(4, launch(['--two', '--server=ws://localhost:9000']))
        mira.terminate.assert_not_called()
        self.assertGreaterEqual(mira.poll.call_count, 2)

    def test_busy_port(self):
        """An existing listener cannot satisfy a startup request."""
        folder = self.directory
        (folder / 'request').touch()
        child = self.pending(folder)
        with socket.socket() as busy:
            busy.bind(('127.0.0.1', 0))
            busy.listen(1)
            with patch.dict(os.environ, JADV_PORT=str(busy.getsockname()[1])):
                self.assertEqual(1, game['supervise']([child], folder, 'nachschub'))
        self.assertFalse((folder / 'ready').exists())
        self.assertIn('belegt', (folder / 'failed').read_text(encoding='utf-8'))

    def test_failed_launch(self):
        """A failed second JVM must not leave the first one behind."""
        launch = game['launch']
        first = Mock()
        first.poll.return_value = None
        with patch.dict(launch.__globals__, prepare=Mock(return_value='cp')), \
                patch('subprocess.Popen', side_effect=[first, OSError('second window')]) as start:
            with self.assertRaises(OSError):
                launch(['--two'])
        first.terminate.assert_called_once()
        first.wait.assert_called_once_with(timeout=10)
        self.assertFalse(Path(start.call_args_list[0].kwargs['cwd']).parent.exists())

    def test_early_close(self):
        """Closing both windows while waiting for the listener reaps the server too."""
        supervise = game['supervise']
        child = Mock()
        child.poll.side_effect = [None, 0]
        server = Mock()
        server.address.return_value = None
        server.process.poll.return_value = None
        (self.directory / 'request').touch()
        with patch.dict(supervise.__globals__, DemoServer=Mock(return_value=server)), \
                patch.dict(os.environ, JADV_SAVE=str(self.directory / 'save')):
            self.assertEqual(0, supervise([child], self.directory, None))
        server.process.terminate.assert_called_once()
        server.process.wait.assert_called_once_with(timeout=10)
        self.assertFalse((self.directory / 'ready').exists())

    def test_examples(self):
        unused = self.directory / 'unused'
        for name in ('nachschub', 'frei', 'gesperrt'):
            with self.subTest(name=name), patch.dict(os.environ, JADV_SAVE=str(unused), JADV_WORLD='ignored',
                                                     JADV_SPAWNS='ignored', JADV_PORT='0'):
                folder = self.directory / name
                folder.mkdir()
                (folder / 'request').touch()
                child = self.pending(folder)
                self.assertEqual(0, game['supervise']([child], folder, name))
                level = json.loads((folder / 'save/drachenwiese.json').read_text())['level']
                if name == 'nachschub':
                    self.assertEqual({'west', 'east'}, level['spawns'].keys())
                else:
                    self.assertEqual(name, level['id'])
        self.assertFalse(unused.exists())


if __name__ == '__main__':
    unittest.main()
