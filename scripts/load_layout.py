"""JADV-132 · Temporary service layouts and observed resource use for P128."""
from contextlib import ExitStack
from pathlib import Path
import os
import re
import secrets
import socket
import subprocess
import uuid

from test_operator import Operator
from test_processes import stop_all


def ports():
    """Choose distinct loopback ports for the second service and both internal endpoints."""
    with ExitStack() as stack:
        sockets = [stack.enter_context(socket.socket()) for _ in range(4)]
        for endpoint in sockets:
            endpoint.bind(('127.0.0.1', 0))
        return [str(endpoint.getsockname()[1]) for endpoint in sockets]


def credentials(sync, identities):
    """Trust only the two disposable loopback identities, with passwords off the command line."""
    password = secrets.token_urlsafe(24)

    def keytool(*arguments):
        subprocess.run(['keytool', '-storetype', 'PKCS12', '-storepass:env', 'JADV_TEMP_STORE', *arguments],
                       env=dict(PATH=os.environ['PATH'], JADV_TEMP_STORE=password),
                       cwd=sync, check=True, timeout=20, capture_output=True)

    for name in identities:
        keytool('-genkeypair', '-alias', name, '-keystore', name+'.p12', '-keyalg', 'EC',
                '-groupname', 'secp256r1', '-validity', '1', '-dname', 'CN='+name, '-ext', 'SAN=ip:127.0.0.1')
        keytool('-exportcert', '-keystore', name+'.p12', '-alias', name, '-file', name+'.cer')
        keytool('-importcert', '-keystore', 'peers.p12', '-alias', name, '-file', name+'.cer', '-noprompt')
    return password


class Stores:
    """Treat the verified temporary PostgreSQL owner as a provisioning credential only."""

    def __init__(self, settings, split):
        self.port = os.environ['JADV_TEST_PG_PORT']
        self.admin = ('jadv', settings['JADV_DB_PASSWORD'])
        self.booking = ('load_booking', secrets.token_urlsafe(24))
        self.content = ('load_content', secrets.token_urlsafe(24)) if split else None
        for role in (self.booking, self.content):
            if role:
                self.sql(self.admin, 'jadv_test',
                         f"CREATE ROLE {role[0]} LOGIN NOINHERIT PASSWORD '{role[1]}'")
        self.access('jadv_test', self.booking)
        settings.update(JADV_DB_USER=self.booking[0], JADV_DB_PASSWORD=self.booking[1])

    def sql(self, login, name, statement, deny=False):
        result = subprocess.run(['psql', '-XAtw', '-v', 'ON_ERROR_STOP=1', '-h', '127.0.0.1',
                                 '-p', self.port, '-U', login[0], '-d', name],
                                input=statement, text=True, capture_output=True, timeout=30,
                                env=dict(PATH=os.environ['PATH'], PGPASSWORD=login[1], PGCONNECT_TIMEOUT='5', LC_ALL='C'))
        if deny:
            if not result.returncode or 'permission denied for database' not in result.stderr:
                raise RuntimeError('Expected explicit cross-store refusal')
        elif result.returncode:
            raise RuntimeError('Failed provisioning or testing the disposable store')
        return result.stdout.strip()

    def access(self, name, role):
        self.sql(self.admin, name, f"""REVOKE CONNECT ON DATABASE {name} FROM PUBLIC;
                    GRANT CONNECT,CREATE ON DATABASE {name} TO {role[0]};
                    GRANT EXECUTE ON FUNCTION pg_control_system() TO {role[0]};""")
        if self.sql(role, name, """SELECT current_user,current_database() FROM pg_roles WHERE rolname=current_user
                    AND NOT (rolsuper OR rolinherit OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls)"""
                    ) != role[0]+'|'+name:
            raise RuntimeError('Unexpected effective role')

    def provision(self, runtime, name):
        if not re.fullmatch(r'load_(indexed|linear)(10|50|100)', name):
            raise ValueError('Unknown disposable database')
        self.sql(self.admin, 'postgres', f'CREATE DATABASE {name} TEMPLATE jadv_test')
        self.access(name, self.booking)
        prefix = 'jdbc:postgresql://127.0.0.1:' + self.port + '/'
        runtime['JADV_DB_URL'] = prefix + name
        if self.content:
            other = name+'_content'
            self.sql(self.admin, 'postgres', f'CREATE DATABASE {other}')
            self.access(other, self.content)
            self.sql(self.booking, other, 'SELECT 1', True)
            self.sql(self.content, name, 'SELECT 1', True)
            runtime.update(JADV_DB2_URL=prefix+other, JADV_DB2_USER=self.content[0],
                           JADV_DB2_PASSWORD=self.content[1], JADV_TARGET_LEVELS='grenzland=db2')
        print('roles restricted', 2 if self.content else 1, 'crossed refusals', 2 if self.content else 0, flush=True)


def cluster(runtime, jar, url):
    """Migrate the seeded clone and optionally a new content store on the verified cluster."""
    sync = Path(runtime['JADV_TEST_SYNC'])
    primary, secondary = str(uuid.uuid4()), str(uuid.uuid4())
    password = credentials(sync, (primary, secondary))
    game, web, first, second = ports()
    routes = (f'grenzland,{primary},{url},https://127.0.0.1:{first};'
              f'drachenwiese,{secondary},ws://127.0.0.1:{game},https://127.0.0.1:{second}')
    runtime.update(JADV_MODE='CLUSTER', JADV_ROLES='LOGIN,PLAYERS,REGISTRY,SIMULATION',
                   JADV_FIXED_ZONES=routes, JADV_SERVER_ID=primary, JADV_SERVER_NAME='Frontier',
                   JADV_PORT=url.split(':')[-1], JADV_INTERNAL_KEY=str(sync/(primary+'.p12')),
                   JADV_INTERNAL_TRUST=str(sync/'peers.p12'), JADV_INTERNAL_KEY_PASSWORD=password,
                   JADV_INTERNAL_TRUST_PASSWORD=password)
    subprocess.run(['java', '-jar', jar, '--migrate'], env=runtime, check=True, timeout=90)
    return dict(runtime, JADV_SERVER_ID=secondary, JADV_SERVER_NAME='Meadow', JADV_PORT=game,
                JADV_WEB_PORT=web, JADV_TEST_SIDE='west', JADV_INTERNAL_KEY=str(sync/(secondary+'.p12')))


def profile(runtime, side):
    """Separate pause logs outside the package. Do not retain data from unrelated processes."""
    path = Path(runtime['JADV_TEST_SYNC'])/('gc-'+side)
    runtime['JAVA_TOOL_OPTIONS'] = f'-Xmx2g -Xlog:gc=info:file={path}:uptimemillis,level,tags:filecount=0'


def pauses(sync, side):
    """Summarise the JVM lifetime including login, warm-up and orderly shutdown."""
    durations = []
    with (sync/('gc-'+side)).open() as stream:
        for line in stream:
            if ' Pause ' in line:
                durations.append(float(re.search(r' ([0-9.]+)ms$', line)[1]))
    durations.sort()
    ranks = [durations[(len(durations)*p-1)//100] if durations else 0 for p in (50, 95, 99, 100)]
    print('gc', side, 'pauses', len(durations), 'ms total', round(sum(durations), 3),
          'p50 p95 p99 max', *ranks, flush=True)


class Deployment:
    """Own only the two children of this test, including failures during the second launch."""

    def __init__(self):
        self.nodes = []
        self.operators = {}

    def launch(self, start, runtime, jar, side, account, secret):
        profile(runtime, side)
        child, terminal, shown = start(runtime, jar)
        self.nodes.append((child, terminal))
        if shown:
            raise RuntimeError('Seed missing')
        self.operators[side] = Operator(runtime['JADV_WEB_PORT'], account, secret)

    def stop(self, sync):
        for side, (child, _) in zip(self.operators, self.nodes, strict=True):
            self.operators[side].stop()
            if child.wait(timeout=30):
                raise AssertionError('Server failed')
            pauses(sync, side)

    def close(self):
        with ExitStack() as stack:
            for child, terminal in self.nodes:
                stack.callback(stop_all, child, terminal=terminal)
