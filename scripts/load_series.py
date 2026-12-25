"""JADV-65 · P59. Compare isolated deployments with identical seeded data."""
from pathlib import Path
import os
import re
import secrets
import shutil
import subprocess
import time
from test_operator import Operator
from test_processes import stop_all


def replace_once(text, target, replacement):
    """Refuse a stale load fixture before benchmarking a different scenario."""
    if text.count(target) != 1:
        raise ValueError(f'Expected exactly one occurrence of {target!r}')
    return text.replace(target, replacement)


def install(target, linear, roleplay):
    """Compile the deterministic NPC provider only into a temporary copy of the server."""
    shutil.copytree('server/target/quarkus-app', target)
    source = Path('server/src/main/java/org/jadv/server/Possessions.java').read_text()
    npc = target / 'Possessions.java'
    npc.write_text(source[:source.rindex('}')] + ("""
    @Override public java.util.List<org.jadv.protocol.Point> residents() {
        var list=new java.util.ArrayList<org.jadv.protocol.Point>();
        for (int i=0;i<999;i++) list.add(i<6?new org.jadv.protocol.Point(10+3*i,12):
                new org.jadv.protocol.Point(102.5+122*(i%32),102.5+122*(i/32)));
        return list;
    }
}
""").replace("i<999", "i<997" if roleplay else "i<999"))
    cp = os.pathsep.join(str(target / name / '*') for name in ['app','lib/main','lib/boot'])

    def compile_into(path, archive):
        classes = target / path.stem
        classes.mkdir()
        subprocess.run(['javac','-proc:none','-cp',cp,'-d',classes,path], check=True, timeout=90)
        subprocess.run(['jar','uf',next(target.glob(archive)),'-C',classes,'.'],check=True,timeout=90)

    compile_into(npc, 'app/server-*.jar')
    if roleplay:
        # Only the disposable test copy includes the meadow meeting point and periodic effects.
        worlds = target / 'Worlds.java'
        text = Path('server/src/main/java/org/jadv/server/Worlds.java').read_text()
        text = replace_once(text, 'boolean smith() { return "drachenwiese".equals(level); }',
                            'boolean smith() { return original; }')
        text = replace_once(text, 'active.put(hero.id(),area);', """
        active.put(hero.id(),area);
        var timed=accounts.possessions.effects(hero.id(),clock.millis());
        for (String kind:List.of("heal","group.position"))
            timed.apply(new Effects.Rule(kind,1,kind,kind,Effects.Basis.INSTANCE,180000,
                    kind.equals("heal")?1000:0,1,Effects.Repeat.REFRESH,Effects.Scope.PER_CASTER,
                    1,false,true,false),hero.id(),hero.id());
        """)
        worlds.write_text(text)
        compile_into(worlds, 'app/server-*.jar')
    if linear:
        party = target / 'Party.java'
        text = Path('world/src/main/java/de/jadventure/world/Party.java').read_text()
        for method, result in [('residentsNear','residents'), ('itemsNear','stock.pieces().values()')]:
            start = text.index('{', text.index(' '+method+'(Walker self)'))
            end = text.index('\n    }',start)
            text = text[:start]+'{\n        return '+result+';'+text[end:]
        party.write_text(text)
        compile_into(party, 'lib/main/org.jadv.world-*.jar')


def series(temp, app, base, settings, start, url, web, counts=(10,50,100), variants=('linear','indexed'), roleplay=False):
    """Run a new server and JavaFX profile for each window."""
    cp = os.pathsep.join(['server/target/test-classes','server/target/quarkus-app/app/*',
                         'server/target/quarkus-app/lib/main/*','server/target/quarkus-app/lib/boot/*'])
    secret = secrets.token_urlsafe(24)
    pg = settings['JADV_DB_PROFILE'] == 'postgresql'
    env = dict(settings,JADV_TEST_SECRET=secret,JADV_TEST_SYNC=str(temp),JADV_ACCOUNT_LEVEL='grenzland')
    if pg:
        env['JADV_TEST_PG_PORT'] = os.environ['JADV_TEST_PG_PORT']
        env['JADV_TEST_PG_CLUSTER'] = os.environ['JADV_TEST_PG_CLUSTER']
    if roleplay:
        env['JADV_TEST_RPG'] = 'yes'
    subprocess.run(['java','-cp',cp,'org.jadv.server.LoadSeed'],env=env,check=True,timeout=180)
    for variant in variants:
        target = temp / variant
        install(target,variant=='linear',roleplay)
        for n in counts:
            sync = target / str(n)
            sync.mkdir()
            runtime = dict(settings,JADV_ACCOUNT_LEVEL='grenzland',JAVA_TOOL_OPTIONS='-Xmx2g')
            if pg:
                port = env['JADV_TEST_PG_PORT']
                name = 'load_' + variant + str(n)
                subprocess.run(['createdb','-h','127.0.0.1','-p',port,'-U','jadv','-T','jadv_test',name],
                               env=dict(PATH=os.environ['PATH'],PGPASSWORD=settings['JADV_DB_PASSWORD']),check=True,timeout=90)
                runtime['JADV_DB_URL'] = 'jdbc:postgresql://127.0.0.1:' + port + '/' + name
            else:
                shutil.copyfile(temp/'seed.mv.db',sync/'test.mv.db')
                runtime['JADV_DB_PATH'] = str(sync/'test')
            print('scenario',settings['JADV_DB_PROFILE'],variant,n,flush=True)
            server, terminal, shown = start(runtime,target/'quarkus-run.jar')
            children = []

            def wait_for(marker, limit=90):
                deadline = time.monotonic() + limit
                while not (sync/marker).exists():
                    if time.monotonic()>deadline or any(child.poll() is not None for child in children):
                        raise RuntimeError('Lost participant before '+marker)
                    time.sleep(.01)

            try:
                if shown:
                    raise RuntimeError('Seed missing')
                operator = Operator(web,'LoadAdmin',secret)
                client = dict(base,JADV_TEST_SECRET=secret,JADV_TEST_RPG='yes' if roleplay else 'no',JADV_TEST_SYNC=str(sync),JADV_TEST_NEXT='',JAVA_TOOL_OPTIONS='-Duser.home='+str(sync))
                children.append(subprocess.Popen([app/'Contents/MacOS/JAdventure',url,'load','Guest0'],env=client))
                wait_for('visible')
                path = os.pathsep.join([str(app/'Contents/app/*'),'client/target/test-classes'])
                children.append(subprocess.Popen(['java','-cp',path,'org.jadv.client.LoadCheck',url,str(n)],env=client))
                wait_for('ready')
                previous = operator.metrics()
                started = time.monotonic()
                print('initial',previous,flush=True)
                if roleplay and f'Gruppenposition {n}\n' not in previous:
                    raise AssertionError('Missing active grants')
                players = re.search(r'^Verbindungen (\d+) Spieler (\d+) Pausiert (\d+) Magier (\d+)$', previous, re.M)
                pieces = re.search(r'\bNPC (\d+) Stücke (\d+)$', previous, re.M)
                if (not players or tuple(map(int, players.groups())) != (n, n, 0, 2)
                        or not pieces or tuple(map(int, pieces.groups())) != (1000, 10000)):
                    raise AssertionError('Population mismatch')
                (sync/'begin').touch()
                heaps = []
                for i in range(4):
                    time.sleep(3)
                    heaps.append(int(re.search(r'Heapbytes (\d+)',operator.metrics())[1]))
                wait_for('sample')
                current = operator.metrics()
                elapsed = time.monotonic() - started
                print("counter interval seconds", elapsed, flush=True)
                print('final',current,'heap samples',heaps,flush=True)
                for key in ['Kandidaten','Sichtbar','Sichtlinien','Anfragen','Eingangsbytes','Ausgangsbytes']:
                    delta = int(re.search(key+r' (\d+)',current)[1])-int(re.search(key+r' (\d+)',previous)[1])
                    print(key,delta,'per player/s',round(delta/n/elapsed,2))
                (sync/'done').touch()
                for child in children:
                    if child.wait(timeout=20):
                        raise AssertionError('Driver failed')
                time.sleep(1)
                print('after',operator.metrics().split('Schritte')[0],flush=True)
                operator.stop()
                if server.wait(timeout=20):
                    raise AssertionError('Server failed')
            finally:
                stop_all(*children, server, terminal=terminal)
