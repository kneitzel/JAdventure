"""JADV-133. Reap disposable test processes before removing their working files."""
from contextlib import contextmanager
import os
from pathlib import Path
import shutil
import sys
import tempfile
import subprocess


def stop_all(*children, terminal=None, grace=10, forced=5):
    """Stop each child even if a sibling cannot be reaped. Always release the terminal."""
    # An outer finally may close the terminal after a separate child cleanup failed.
    previous = sys.exception()
    errors = []
    try:
        for child in children:
            if child is None:
                continue
            try:
                if child.poll() is None:
                    child.terminate()
                    try:
                        child.wait(timeout=grace)
                    except subprocess.TimeoutExpired:
                        child.kill()
                        child.wait(timeout=forced)
            except (OSError, subprocess.TimeoutExpired) as failure:
                errors.append(failure)
    finally:
        if terminal is not None:
            try:
                os.close(terminal)
            except OSError as failure:
                if not errors:
                    if isinstance(previous, ShutdownError):
                        raise ShutdownError('Incomplete nested shutdown', [previous, failure]) from previous
                    raise
                errors.append(failure)
    if errors:
        raise ShutdownError('Incomplete test process shutdown', errors)


class ShutdownError(ExceptionGroup):
    """At least one process may still own the temporary database."""


@contextmanager
def disposable_profile():
    """Only delete the test profile after all children have been reaped."""
    folder = Path(tempfile.mkdtemp(prefix='jadv-ui-', dir='/tmp'))
    keep = False
    try:
        yield folder
    except ShutdownError:
        keep = True
        print(f'Unconfirmed child exit. Preserved test profile {folder}', file=sys.stderr)
        raise
    finally:
        if not keep:
            shutil.rmtree(folder)


def require_fresh_cluster(port, marker, password):
    """Verify the runner's identity and empty application database in one read-only probe."""
    query = """SELECT system_identifier, NOT EXISTS (
        SELECT 1 FROM pg_namespace WHERE nspname NOT IN ('public','information_schema') AND LEFT(nspname,3)<>'pg_'
        UNION ALL SELECT 1 FROM pg_class WHERE relnamespace='public'::regnamespace
        UNION ALL SELECT 1 FROM pg_depend WHERE refclassid='pg_namespace'::regclass
            AND refobjid='public'::regnamespace
    ) FROM pg_control_system()"""
    actual = subprocess.check_output(
        ['psql', '-XAtw', '-h', '127.0.0.1', '-p', str(port), '-U', 'jadv', '-d', 'jadv_test', '-c', query],
        env=dict(PATH=os.environ['PATH'], PGPASSWORD=password), timeout=10, text=True).strip()
    if actual != marker + '|t':
        raise ValueError('Expected empty temporary cluster')
