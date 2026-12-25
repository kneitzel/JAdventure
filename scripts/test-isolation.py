"""JADV-133. Offline failure probes with no user profile, Java process or database."""
import os
from pathlib import Path
import subprocess
import unittest
from unittest.mock import Mock
from test_processes import stop_all, disposable_profile, require_fresh_cluster, ShutdownError


class Isolation(unittest.TestCase):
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

    def test_layout_deadline(self):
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


    def test_demo_refuses_account_settings(self):
        for key in ('JADV_DB_PATH', 'JADV_DB_PROFILE', 'JADV_ACCOUNT_LEVEL', 'JADV_DB_OTHER'):
            result = subprocess.run(['/bin/bash', Path(__file__).with_name('check-play')],
                                    env={'PATH': '/usr/bin:/bin', key: ''}, timeout=5, capture_output=True)
            self.assertEqual(2, result.returncode)
            self.assertIn(b'JADV_DB_', result.stderr)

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


if __name__ == '__main__':
    unittest.main()
