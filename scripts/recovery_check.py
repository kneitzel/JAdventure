"""JADV-43 JADV-66 JADV-68 · P60 P63. Isolated game-process failure and offline restore."""
import os
import secrets
from pathlib import Path
import shutil
import subprocess
import time
from test_operator import Operator
from test_processes import stop_all


def fresh_h2(temp, settings):
    """Require the runner's exact, unused store and independent restore target."""
    base = Path(settings.get('JADV_DB_PATH', ''))
    root = temp.resolve(strict=True)
    if (settings.get('JADV_DB_PROFILE') != 'h2' or not base.is_absolute()
            or base.name != 'accounts' or base.parent.resolve(strict=True) != root
            or any(os.path.lexists(root / name) for name in ('accounts', 'accounts.mv.db', 'copy', 'copy.mv.db'))):
        raise ValueError('Expected fresh temporary H2 accounts and copy paths')
    return dict(settings, JADV_DB_PATH=str(root / 'accounts'))


def check(temp, settings, start, url, web, logins=False):
    """Use only the runner's fresh temporary H2 directory or private local PostgreSQL cluster."""
    pg = settings['JADV_DB_PROFILE'] == 'postgresql'
    if pg:
        port = os.environ['JADV_TEST_PG_PORT']
        if not port.isdecimal() or settings['JADV_DB_URL'] != f'jdbc:postgresql://127.0.0.1:{port}/jadv_test':
            raise ValueError('Temporary cluster required')
    else:
        settings = fresh_h2(temp, settings)
    secret = secrets.token_urlsafe(24)
    settings = dict(settings,JADV_ACCOUNT_LEVEL='grenzland', JADV_DB_POOL_SIZE='2')
    cp = os.pathsep.join(['server/target/test-classes','server/target/quarkus-app/app/*',
                         'server/target/quarkus-app/lib/main/*','server/target/quarkus-app/lib/boot/*'])

    def probe(phase, live=False):
        env = dict(settings,JADV_TEST_SECRET=secret,JADV_TEST_SYNC=str(temp))
        if pg:
            env["JADV_TEST_PG_PORT"] = port
            env['JADV_TEST_PG_CLUSTER'] = os.environ['JADV_TEST_PG_CLUSTER']
        args = ['java','-cp',cp,'org.jadv.server.RecoveryCheck',phase]
        if live:
            return subprocess.Popen(args+[url],env=env)
        subprocess.run(args,env=env,check=True,timeout=25)

    def visit(phase):
        server, terminal, shown = start(settings)
        driver = None

        def wait_for(marker):
            limit = time.monotonic()+25
            while not (temp/marker).exists():
                if time.monotonic()>limit or driver.poll() is not None or server.poll() is not None:
                    raise RuntimeError('No marker '+marker)
                time.sleep(.01)

        try:
            if shown:
                raise RuntimeError('Existing accounts missing')
            operator = Operator(web,'Operator',secret)
            if 'Maximum 2 Wartende 0' not in operator.metrics():
                raise RuntimeError('Pool configuration missing')
            if phase == 'logins':
                env = dict(settings,JADV_TEST_SECRET=secret)
                subprocess.run(['java','-cp',cp,'org.jadv.server.LoginProbe',url],env=env,check=True,timeout=45)
                operator.stop()
                if server.wait(timeout=20):
                    raise RuntimeError('Controlled stop failed')
                return
            driver = probe(phase,True)
            if phase == 'restart':
                if driver.wait(timeout=20):
                    raise RuntimeError('Restored game failed')
            else:
                if phase == 'graceful':
                    wait_for('revoke')
                    operator.request('/admin/flags',id=(temp/'guide').read_text(),active='true')
                    (temp/'revoked').touch()
                wait_for(phase)
            if phase == 'crash':
                server.kill()
                if server.wait(timeout=10) != -9:
                    raise RuntimeError('Expected forced termination')
            else:
                if phase == 'graceful' and 'Verbindungen 2 Spieler 2 Pausiert 0 Magier 0' not in operator.metrics():
                    raise RuntimeError('Unrelated connection or revocation failed')
                operator.stop()
                if server.wait(timeout=20):
                    raise RuntimeError('Controlled stop failed')
            (temp/(phase+'Finished')).touch()
            if driver.wait(timeout=20):
                raise RuntimeError('Unexpected driver exit')
        finally:
            stop_all(driver, server, terminal=terminal)

    probe('seed')
    if logins:
        visit('logins')
        print('OK: logins',settings['JADV_DB_PROFILE'])
        return
    visit('crash')
    probe('killed')
    visit('graceful')
    probe('stopped')
    if pg:
        dump = temp/'backup.dump'
        env = dict(PATH=os.environ['PATH'],PGPASSWORD=settings['JADV_DB_PASSWORD'])
        for tool, args in [('pg_dump',['-Fc','-f',str(dump),'jadv_test']),
                           ('createdb',['jadv_copy']),
                           ('pg_restore',['--exit-on-error','--single-transaction','-d','jadv_copy',str(dump)])]:
            subprocess.run([tool,'-h','127.0.0.1','-p',port,'-U','jadv']+args,check=True,env=env,timeout=30)
        settings['JADV_DB_URL'] = f'jdbc:postgresql://127.0.0.1:{port}/jadv_copy'
    else:
        with (temp/'accounts.mv.db').open('rb') as original, (temp/'copy.mv.db').open('xb') as copy:
            shutil.copyfileobj(original, copy)
        settings['JADV_DB_PATH'] = str(temp/'copy')
    probe('restored')
    # The original absolute deadline must also expire while this copy is offline.
    time.sleep(max(0, int((temp/'due').read_text())/1000-time.time()+.25))
    visit('restart')
    probe('refilled')
    print('OK: recovery',settings['JADV_DB_PROFILE'])
