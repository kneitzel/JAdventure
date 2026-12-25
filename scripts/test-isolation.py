"""JADV-133. Offline failure probes with no user profile, Java process or database."""
import os
from pathlib import Path
import subprocess
import unittest
from unittest.mock import Mock
from test_processes import stop_all, disposable_profile, require_fresh_cluster, ShutdownError


class Isolation(unittest.TestCase):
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
