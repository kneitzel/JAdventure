"""JADV-133. Offline failure probes with no user profile, Java process or database."""
import os
from pathlib import Path
import subprocess
import sys
import unittest
from unittest.mock import Mock
from test_processes import stop_all, disposable_profile, require_fresh_cluster, ShutdownError


class Isolation(unittest.TestCase):
    def test_pair_shutdown_failure(self):
        """Keep both work directories if one game process cannot be reaped."""
        from unittest.mock import patch
        from runpy import run_path
        launcher = run_path(str(Path(__file__).with_name('start-game.py')))['launch']
        first, second = Mock(), Mock()
        first.communicate.side_effect = subprocess.TimeoutExpired('start', 40)
        first.poll.return_value = second.poll.return_value = None
        first.wait.side_effect = subprocess.TimeoutExpired('stop', 5)
        with patch.dict(launcher.__globals__, prepare=lambda: 'isolated'), \
                patch('subprocess.Popen', side_effect=[first, second]) as start:
            with self.assertRaises(ShutdownError):
                launcher(['--two', '--check-start'])
        second.wait.assert_called_once_with(timeout=10)
        first.kill.assert_called_once()
        first.wait.assert_called_with(timeout=5)
        a, b = [Path(call.kwargs['cwd']) for call in start.call_args_list]
        self.assertNotEqual(a, b)
        self.assertEqual(a.parent, b.parent)
        self.assertTrue(a.is_dir() and b.is_dir())
        a.rmdir()
        b.rmdir()
        a.parent.rmdir()

    def test_terminal_failure(self):
        from test_processes import terminal_process, drain_terminal
        from unittest.mock import patch
        master, slave = os.pipe()
        with patch('pty.openpty', return_value=(master, slave)), patch('subprocess.Popen', side_effect=FileNotFoundError):
            with self.assertRaises(FileNotFoundError):
                terminal_process(['missing'], {})
        for fd in (master, slave):
            with self.assertRaises(OSError):
                os.fstat(fd)
        with open(os.devnull, 'rb') as stream:
            duplicate = os.dup(stream.fileno())
            with patch('os.dup', return_value=duplicate), patch('threading.Thread.start', side_effect=RuntimeError):
                with self.assertRaises(RuntimeError):
                    drain_terminal(stream.fileno())
            with self.assertRaises(OSError):
                os.fstat(duplicate)
            os.fstat(stream.fileno())

    def test_interrupted_shutdown(self):
        for interruption in (KeyboardInterrupt, SystemExit):
            child = Mock()
            child.poll.return_value = None
            child.wait.side_effect = interruption
            other = Mock()
            other.poll.return_value = None
            with self.assertRaises(interruption), disposable_profile() as folder:
                stop_all(child, other, terminal=-1)
            other.terminate.assert_called_once()
            other.wait.assert_called_once_with(timeout=10)
            self.assertTrue(folder.is_dir())
            folder.rmdir()

    def test_nested_interrupted_shutdown(self):
        for error in (None, OSError('still running'), SystemExit('second')):
            outer = Mock() if error else None
            if outer is not None:
                outer.poll.return_value = None
                outer.terminate.side_effect = error
            last = Mock()
            last.poll.return_value = None
            child = Mock()
            child.poll.return_value = None
            child.wait.side_effect = KeyboardInterrupt
            with self.assertRaises(KeyboardInterrupt) as failure, disposable_profile() as profile:
                try:
                    stop_all(child)
                finally:
                    stop_all(outer, last, terminal=-1)
            last.wait.assert_called_once_with(timeout=10)
            if isinstance(error, SystemExit):
                self.assertIn('SystemExit', failure.exception.__notes__[0])
            self.assertTrue(profile.is_dir())
            profile.rmdir()
            self.assertEqual(1 if outer is None else 2, len(failure.exception.__notes__))

    def test_recovery_paths(self):
        from recovery_check import fresh_h2
        with disposable_profile() as root:
            env = dict(JADV_DB_PROFILE='h2', JADV_DB_PATH=str(root/'accounts'))
            self.assertEqual(str(root.resolve()/'accounts'), fresh_h2(root, env)['JADV_DB_PATH'])
            for wrong in (root/'other', root.parent/'accounts'):
                with self.assertRaises(ValueError):
                    fresh_h2(root, dict(env, JADV_DB_PATH=str(wrong)))
            for name in ('accounts.mv.db', 'copy.mv.db'):
                file = root/name
                file.symlink_to(root/'missing')
                with self.assertRaises(ValueError):
                    fresh_h2(root, env)
                file.unlink()
                file.touch()
                with self.assertRaises(ValueError):
                    fresh_h2(root, env)
                file.unlink()

    def test_operator_requires_form(self):
        from test_operator import Operator
        with unittest.mock.patch('urllib.request.build_opener') as build:
            browser = build.return_value
            browser.open.return_value.__enter__.return_value.read.return_value = b'<html></html>'
            with self.assertRaisesRegex(RuntimeError, 'CSRF'):
                Operator(1, 'user', 'test')
            browser.open.assert_called_once_with('http://127.0.0.1:1/', data=None, timeout=15)

    def test_process_deadline(self):
        from test_processes import bounded
        with unittest.mock.patch('subprocess.Popen') as start:
            child = start.return_value
            child.poll.return_value = None
            child.wait.side_effect = subprocess.TimeoutExpired('java', 60)
            with self.assertRaises(ShutdownError), disposable_profile() as folder:
                bounded(['java'], 60)
            self.assertTrue(folder.is_dir())
            folder.rmdir()
            child.kill.assert_called_once()
            self.assertEqual([unittest.mock.call(timeout=t) for t in (60, 10, 5)], child.wait.call_args_list)


    def test_retired_desktop_options(self):
        for command in (['/bin/bash', 'check-database', '--accounts'],
                        [sys.executable, '-B', 'check-accounts.py', '--frontier', '--sessions']):
            result = subprocess.run(command, cwd=Path(__file__).parent, timeout=5, capture_output=True)
            self.assertEqual(2, result.returncode)
            self.assertIn(command[-1].encode(), result.stderr)

    def test_preserve_only_if_exit_unknown(self):
        with disposable_profile() as ordinary:
            self.assertTrue(ordinary.is_dir())
        self.assertFalse(ordinary.exists())
        with self.assertRaises(SystemExit), disposable_profile() as clean:
            raise SystemExit(0)
        self.assertFalse(clean.exists())
        with self.assertRaises(ShutdownError), disposable_profile() as preserved:
            raise ShutdownError('stuck', [TimeoutError()])
        self.assertTrue(preserved.is_dir())
        preserved.rmdir()

    def test_failed_close_does_not_hide_unreaped_child(self):
        stuck = Mock()
        stuck.poll.return_value = None
        stuck.wait.side_effect = subprocess.TimeoutExpired('stuck', 1)
        with self.assertRaises(ShutdownError) as failure, disposable_profile() as profile:
            stop_all(stuck, terminal=-1)
        self.assertTrue(profile.is_dir())
        profile.rmdir()
        self.assertIsInstance(failure.exception.exceptions[0], subprocess.TimeoutExpired)
        self.assertIsInstance(failure.exception.exceptions[1], OSError)
        with self.assertRaises(OSError):
            stop_all(terminal=-1)

    def test_terminal_interrupt_after_failed_reap(self):
        from unittest.mock import patch
        stuck = Mock()
        stuck.poll.return_value = None
        stuck.wait.side_effect = subprocess.TimeoutExpired('stuck', 1)
        for signal in (KeyboardInterrupt, SystemExit):
            with self.assertRaises(signal), disposable_profile() as profile:
                with patch('os.close', side_effect=signal):
                    stop_all(stuck, terminal=-1)
            self.assertTrue(profile.is_dir())
            profile.rmdir()

    def test_nested_shutdown_preserves_profile(self):
        stuck = Mock()
        stuck.poll.return_value = None
        stuck.terminate.side_effect = OSError('still running')
        with self.assertRaises(ShutdownError), disposable_profile() as profile:
            try:
                stop_all(stuck)
            finally:
                stop_all(terminal=-1)
        self.assertTrue(profile.is_dir())
        profile.rmdir()

    def test_cluster(self):
        with unittest.mock.patch('subprocess.check_output', side_effect=['42|t', '43|t', '42|f']):
            require_fresh_cluster(5432, '42', 'synthetic')
            for _ in range(2):
                with self.assertRaises(ValueError):
                    require_fresh_cluster(5432, '42', 'synthetic')

    def test_escalate_and_continue(self):
        first, second = Mock(), Mock()
        first.poll.return_value = second.poll.return_value = None
        first.wait.side_effect = subprocess.TimeoutExpired('stuck', 1)
        second.wait.side_effect = [subprocess.TimeoutExpired('slow', 1), -9]
        read, write = os.pipe()
        try:
            with self.assertRaises(ExceptionGroup) as failures:
                stop_all(None, first, second, terminal=write, grace=2, forced=1)
            self.assertEqual(1, len(failures.exception.exceptions))
            for child in (first, second):
                child.terminate.assert_called_once()
                child.kill.assert_called_once()
                self.assertEqual([unittest.mock.call(timeout=2), unittest.mock.call(timeout=1)],
                                 child.wait.call_args_list)
            with self.assertRaises(OSError):
                os.fstat(write)
        finally:
            os.close(read)


class LoadEvidence(unittest.TestCase):
    """JADV-132. Reject incomplete or contradictory load reports."""

    def test_views(self):
        import contextlib
        import io
        import tempfile
        from load_series import Scenario, verify_views
        with tempfile.TemporaryDirectory() as folder, contextlib.redirect_stdout(io.StringIO()):
            target = Path(folder)
            report = target/'views'
            valid = ''.join(f'Guest{i} events=20 full={int(i==5)} builds=20 reused=0 floors=12 expired=0 endpoints=55 poses=10 bytes=99 '
                            'waitCount=20 waitNs=24 waitMaxNs=5 buildCount=20 buildNs=28 buildMaxNs=6 '
                            'intervalCount=19 intervalNs=41 intervalMaxNs=12 '
                            'candidates=12 rays=1 reference=50 avoided=38\n' for i in range(6))
            report.write_text(valid)
            verify_views(target, Scenario(6, streaming=False))
            stationary = valid.replace('builds=20 reused=0 floors=12', 'builds=0 reused=20 floors=0', 1)
            report.write_text(stationary.replace('candidates=12 rays=1 reference=50 avoided=38',
                                                 'candidates=0 rays=0 reference=0 avoided=0', 1))
            verify_views(target, Scenario(6, streaming=False))
            quiet = (stationary.splitlines()[0].replace('events=20','events=0 credits=0 unacknowledged=0')
                     .replace('bytes=99','bytes=0').replace('candidates=12 rays=1 reference=50 avoided=38',
                                                           'candidates=0 rays=0 reference=0 avoided=0'))
            report.write_text(quiet+'\nGuest100 events=0 bytes=0\n')
            verify_views(target, Scenario(1, pressure=True, workload='idle'))
            with self.assertRaises(AssertionError):
                verify_views(target, Scenario(1, pressure=True, workload='move'))
            report.write_text(quiet+'\nGuest100 events=1 bytes=7\n')
            with self.assertRaises(AssertionError):
                verify_views(target, Scenario(1, pressure=True, workload='idle'))
            for fault in (valid.replace('poses=10', 'poses=-1'), valid.split('Guest5')[0], valid.replace('full=1', 'full=0'),
                          valid.replace('waitCount=20 ', ''), valid.replace('waitCount=20', 'waitCount=19'),
                          valid.replace('buildCount=20', 'buildCount=21'), valid.replace('intervalCount=19', 'intervalCount=20'),
                          valid.replace('buildMaxNs=6', 'buildMaxNs=29'), valid.replace('waitMaxNs=5', 'waitMaxNs=-1'),
                          valid.replace('avoided=38', 'avoided=50'), valid.replace('builds=20', 'builds=0'),
                          valid.replace('floors=12','floors=21'), valid.replace('expired=0','expired=-1'),
                          valid.replace('builds=20','builds=19')):
                report.write_text(fault)
                with self.assertRaises(AssertionError):
                    verify_views(target, Scenario(6, streaming=False))

    def test_rates(self):
        import contextlib
        import io
        from load_series import counters, rates
        start = ('Kandidaten 4 Sichtbar 4 Sichtlinien 40\nKandidaten 10 Sichtbar 3 Sichtlinien 40\n'
                 'Anfragen 40 Eingangsbytes 50 Ausgangsbytes 80')
        self.assertEqual(14, counters(start)['Kandidaten'])
        self.assertEqual(40, counters(start)['Sichtlinien'])
        end = start.replace('Ausgangsbytes 80','Ausgangsbytes 100')
        with contextlib.redirect_stdout(io.StringIO()) as out:
            rates({'main': (4, start), 'west': (5, start)}, {'main': (6, end), 'west': (9, end)}, 10)
            self.assertIn('Ausgangsbytes 40 per player/s 1.5', out.getvalue())
            with self.assertRaises(AssertionError):
                rates({'main': (4, end)}, {'main': (6, start)}, 10)

    def test_population(self):
        from load_series import Scenario, check_population
        main = ('Verbindungen 50 Spieler 50 Pausiert 0 Magier 2\nEffekte 50 Gruppenposition 50\n'
                'Gesamtbestand 10000\nNPC 1000 Stücke 9600\n')
        west = 'Verbindungen 50 Spieler 50 Pausiert 0 Magier 0\nEffekte 50 Gruppenposition 50\nNPC 1 Stücke 400\n'
        check_population(main, west, Scenario(100, 50, remote=True))
        for missing in ('', west.replace('Spieler 50','Spieler 49'), west.replace('400','399'),
                        west.replace('Gruppenposition 50','Gruppenposition 500')):
            with self.assertRaises(AssertionError):
                check_population(main, missing, Scenario(100, 50, remote=True))

    def test_options(self):
        import contextlib
        import io
        from load_series import load_options
        self.assertEqual(15, load_options(['--rpg-load']).seconds)
        self.assertTrue(load_options(['--rpg-load','--overview']).overview)
        self.assertFalse(load_options(['--rpg-load']).overview)
        self.assertTrue(load_options(['--rpg-load','--players','100','--layout','local','--seconds','28800']).exercise)
        with contextlib.redirect_stderr(io.StringIO()):
            for option in (['--seconds', '16'], ['--stag'], ['--layout', 'shared'],
                           ['--allocations','--seconds','300'], ['--pressure'], ['--combat','--workload','idle'], ['--players', '100', '--smoke'], ['--seconds', '28800'],
                           ['--workload','idle','--exercise'], ['--players','100','--seconds','3600']):
                with self.assertRaises(SystemExit):
                    load_options(['--rpg-load', *option])


if __name__ == '__main__':
    unittest.main()
