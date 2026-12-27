"""JADV-133. Reap disposable test processes before removing their working files."""
from contextlib import contextmanager
from contextvars import ContextVar
import os
from pathlib import Path
import shutil
import sys
import tempfile
import subprocess


_uncertain = ContextVar('unconfirmed_child_exit', default=False)


def seed_store(temp, settings, secret, *, counters=False, roleplay=False):
    """Populate only LoadSeed's freshly verified disposable store."""
    cp = os.pathsep.join(['server/target/test-classes','server/target/quarkus-app/app/*',
                         'server/target/quarkus-app/lib/main/*','server/target/quarkus-app/lib/boot/*'])
    env = dict(settings,JADV_TEST_SECRET=secret,JADV_TEST_SYNC=str(temp),
               JADV_ACCOUNT_LEVEL='drachenwiese' if counters else 'grenzland')
    if settings['JADV_DB_PROFILE'] == 'postgresql':
        for key in ('JADV_TEST_PG_PORT','JADV_TEST_PG_CLUSTER'):
            env[key] = os.environ[key]
    if counters:
        env['JADV_TEST_COUNTERS'] = 'yes'
    if roleplay:
        env['JADV_TEST_RPG'] = 'yes'
    subprocess.run(['java','-cp',cp,'org.jadv.server.LoadSeed'],env=env,check=True,timeout=60 if counters else 180)


def stop_all(*children, terminal=None, grace=10, forced=5):
    """Stop each child even if a sibling cannot be reaped. Always release the terminal."""
    # An outer finally may close the terminal after a separate child cleanup failed.
    previous = sys.exception()
    nested = _uncertain.get() and isinstance(previous, (KeyboardInterrupt, SystemExit))
    interrupted = None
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
                _uncertain.set(True)
                errors.append(failure)
            except (KeyboardInterrupt, SystemExit) as failure:
                _uncertain.set(True)
                if interrupted is None:
                    interrupted = failure
                else:
                    interrupted.add_note(f'Further interruption: {failure!r}')
    except BaseException as failure:
        interrupted = failure
        # Preserve the profile even when an outer cleanup also fails.
        _uncertain.set(True)
        raise
    finally:
        if terminal is not None:
            try:
                os.close(terminal)
            except OSError as failure:
                if interrupted is None and not errors and not nested:
                    if isinstance(previous, ShutdownError):
                        raise ShutdownError('Incomplete nested shutdown', [previous, failure]) from previous
                    raise
                errors.append(failure)
    if nested:
        if interrupted is not None:
            previous.add_note(f'Nested interruption: {interrupted!r}')
        for error in errors:
            previous.add_note(f'Nested cleanup failed: {error}')
    elif interrupted is not None:
        for error in errors:
            interrupted.add_note(f'Cleanup failed: {error}')
        raise interrupted
    elif errors:
        raise ShutdownError('Incomplete test process shutdown', errors)


class ShutdownError(ExceptionGroup):
    """At least one process may still own the temporary database."""


@contextmanager
def disposable_profile(*, parent='/tmp'):
    """Only delete the test profile after all children have been reaped."""
    folder = Path(tempfile.mkdtemp(prefix='jadv-ui-', dir=parent))
    scope = _uncertain.set(False)
    try:
        yield folder
    except ShutdownError:
        _uncertain.set(True)
        raise
    finally:
        keep = _uncertain.get()
        _uncertain.reset(scope)
        if keep:
            print(f'Unconfirmed child exit. Preserved test profile {folder}', file=sys.stderr)
        else:
            shutil.rmtree(folder)


def require_fresh_cluster(port, marker, password):
    """Verify the runner's identity and empty application database in one read-only probe."""
    query = """SELECT system_identifier, NOT EXISTS (
        SELECT 1 FROM pg_namespace WHERE nspname NOT IN ('public','information_schema') AND LEFT(nspname,3)<>'pg_'
        UNION ALL SELECT 1 FROM pg_largeobject_metadata
        UNION ALL SELECT 1 FROM pg_event_trigger
        UNION ALL SELECT 1 FROM pg_publication
        UNION ALL SELECT 1 FROM pg_class WHERE relnamespace='public'::regnamespace
        UNION ALL SELECT 1 FROM pg_depend WHERE refclassid='pg_namespace'::regclass
            AND refobjid='public'::regnamespace
    ) FROM pg_control_system()"""
    actual = subprocess.check_output(
        ['psql', '-XAtw', '-h', '127.0.0.1', '-p', str(port), '-U', 'jadv', '-d', 'jadv_test', '-c', query],
        env=dict(PATH=os.environ['PATH'], PGPASSWORD=password), timeout=10, text=True).strip()
    if actual != marker + '|t':
        raise ValueError('Expected empty temporary cluster')


def terminal_process(command, settings, *, cwd=None):
    """Give the caller a child and master only after successful creation."""
    import pty
    master, slave = pty.openpty()
    child = None
    try:
        try:
            child = subprocess.Popen(command, env=settings, cwd=cwd, stdin=slave, stdout=slave, stderr=slave)
        finally:
            os.close(slave)
    except BaseException:
        stop_all(child, terminal=master)
        raise
    return child, master


def drain_terminal(master):
    """Transfer the duplicate to the reader only when its thread starts."""
    import threading

    def drain(fd):
        try:
            while os.read(fd, 16384):
                pass
        except OSError:
            pass
        finally:
            os.close(fd)

    duplicate = os.dup(master)
    try:
        threading.Thread(target=drain, args=(duplicate,), daemon=True).start()
    except BaseException:
        os.close(duplicate)
        raise


def bounded(command, timeout):
    """Enforce an external deadline even when the JavaFX event thread stops."""
    child = subprocess.Popen(command)
    try:
        code = child.wait(timeout=timeout)
        if code:
            raise subprocess.CalledProcessError(code, command)
    finally:
        stop_all(child)
