"""Simulate preparation and cleanup without connecting to a Docker daemon."""

import os
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest
from unittest.mock import patch


class ProfileTest(unittest.TestCase):
    def test_cleanup_keeps_its_own_profile(self):
        helpers = Path(__file__).parent
        stack = runpy.run_path(str(helpers / 'check-compose-local.py'))['Stack']
        launcher = runpy.run_path(str(helpers / 'world-compose'))
        inherited = dict(os.environ, COMPOSE_PROJECT_NAME='ordinary', COMPOSE_FILE='foreign.yaml',
                         JADV_COMPOSE_WORLD='foreign', DOCKER_CONTEXT='selected')
        with tempfile.TemporaryDirectory() as scratch, patch.object(subprocess, 'run') as invoke:
            invoke.return_value = subprocess.CompletedProcess([], 0, "", "")
            for test in (False, True):
                profile = Path(scratch) / 'proof' / ('test' if test else 'normal')
                profile.mkdir(parents=True)
                probe = stack(Path(scratch), 'proof', Path(scratch), ['docker'], inherited, test=test)
                probe.run('down', '--volumes')
                command = invoke.call_args.args[0]
                self.assertEqual(command[command.index('-p')+1], launcher['profile_name'](profile.resolve(), test))
                self.assertEqual(command[-2:], ['down', '--volumes'])
                env = invoke.call_args.kwargs['env']
                for variable in ['COMPOSE_PROJECT_NAME', 'COMPOSE_FILE', 'JADV_COMPOSE_WORLD']:
                    self.assertNotIn(variable, env)
                self.assertEqual(env['DOCKER_CONTEXT'], 'selected')


if __name__ == '__main__':
    unittest.main()
