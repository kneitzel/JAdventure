#!/usr/bin/env python3
"""Compare the accepted starter and valuation scenarios using one private Compose test deployment."""

import argparse
import os
from pathlib import Path
import runpy
import secrets
import subprocess
import tempfile
import time

PROJECT = Path(__file__).resolve().parents[1]
RACES = ('human', 'orc')
CLASSES = ('warrior', 'paladin', 'rogue', 'mage', 'priest')


def catalog_sql(stack, statement, *, retry_busy=False):
    """Provision via the existing database container's private Unix socket."""
    expires = time.monotonic() + 15
    while True:
        reply = stack.run('exec', '-T', 'db', 'gosu', 'postgres', 'psql',
                          '--no-psqlrc', '--no-password', '--quiet', '--set=ON_ERROR_STOP=1',
                          '--set=VERBOSITY=verbose', '-U', 'postgres', '-d', 'postgres',
                          '-c', statement, check=False)
        if reply.returncode == 0:
            return
        if not retry_busy or '55006' not in reply.stderr or time.monotonic() >= expires:
            raise RuntimeError(f'Cannot provision a dedicated test catalogue: {reply.stderr.strip()}')
        time.sleep(.25)


def create_catalog(stack, name, *, template=None, retry_busy=False):
    """Create one genuinely independent PostgreSQL store and retain restricted access."""
    source = '' if template is None else f' TEMPLATE "{template}"'
    catalog_sql(stack, f'CREATE DATABASE "{name}" OWNER jadventure_app{source}', retry_busy=retry_busy)
    catalog_sql(stack, f'REVOKE ALL ON DATABASE "{name}" FROM PUBLIC')


def run_matrix(stack, output, prefix):
    """Run the same game assertions for each backend and require all comparison markers."""
    environment = dict(stack.environment, JADV_TEST_M2_PG_PREFIX=prefix, JADV_TEST_M2_PG_PORT=str(stack.db),
                       JADV_TEST_M2_PG_PASSWORD_FILE=str(stack.password))
    command = [PROJECT / 'mvnw', '-B', '-ntp', '-pl', 'server', '-am',
               '-Dtest=M1ProgressionTest,AuthoredItemRevaluationTest',
               '-Dsurefire.failIfNoSpecifiedTests=false', 'test']
    report = output / 'maven-matrix.log'
    with report.open('x') as log:
        outcome = subprocess.run(command, cwd=PROJECT, env=environment, timeout=1800, stdout=log,
                                 stderr=subprocess.STDOUT)
    if outcome.returncode:
        raise RuntimeError(f'M2 database comparison failed. See {report}')
    summary = [line for line in report.read_text().splitlines()
               if line.startswith(('M2_M1_PARITY ', 'M2_REVALUATION_PARITY '))]
    if (sum(line.startswith('M2_M1_PARITY ') for line in summary) != 10
            or sum(line.startswith('M2_REVALUATION_PARITY ') for line in summary) != 1):
        raise RuntimeError('The comparison did not cover all ten starter cases and the restart revaluation.')
    print('\n'.join(summary), flush=True)


def main():
    """Use only the already reviewed local server image and temporary test profile."""
    options = argparse.ArgumentParser(description=main.__doc__)
    options.add_argument('--out', required=True, type=Path)
    options.add_argument('--image', required=True, help='Exact locally reviewed server image ID')
    args = options.parse_args()
    output = args.out.resolve()
    if output.is_relative_to(PROJECT):
        raise ValueError('Keep test output outside the checkout.')
    os.umask(0o077)
    output.mkdir(mode=0o700, parents=True, exist_ok=True)
    environment = dict(os.environ)
    environment.pop('BUILDKIT_HOST', None)
    environment.pop('BUILDX_BUILDER', None)
    environment.update(DOCKER_BUILDKIT='0', COMPOSE_BAKE='false')
    docker = runpy.run_path(str(PROJECT / 'scripts' / 'world-compose'))['local_docker'](environment)
    compose = runpy.run_path(str(PROJECT / 'scripts' / 'check-compose-local.py'))
    prefix = 'm2_' + secrets.token_hex(6) + '_'
    with tempfile.TemporaryDirectory(prefix='private-m2-', dir=output) as scratch:
        stack = compose['Stack'](Path(scratch),'matrix',compose['WORLD'],docker,environment,
                                 test=True,pg=True,reuse=args.image)
        try:
            compose['test_profile'](stack)
            assert stack.storage('SELECT COUNT(*) FROM game_world.hero') == '0', 'The template must remain unused.'
            stack.run('stop', 'game')
            template = prefix + 'template'
            create_catalog(stack,template,template='jadventure',retry_busy=True)
            for race in RACES:
                for vocation in CLASSES:
                    create_catalog(stack,prefix+race+'_'+vocation,template=template)
            create_catalog(stack,prefix+'valuation')
            print('M2_COMPOSE source=postgresql-17.12 isolated_catalogues=11 active_game_writer=stopped', flush=True)
            run_matrix(stack,output,prefix)
        finally:
            stack.run('down', '--volumes')


if __name__ == '__main__':
    main()
