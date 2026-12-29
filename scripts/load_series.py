"""JADV-65 JADV-132 · P59 P128. Compare isolated deployments with identical seeded data."""
from dataclasses import dataclass
from pathlib import Path
import os
import hashlib
import re
import secrets
import shutil
import subprocess
import time
from load_layout import Deployment, Stores, cluster
from test_processes import seed_store, stop_all


def replace_once(text, target, replacement):
    """Refuse a stale load fixture before benchmarking a different scenario."""
    if text.count(target) != 1:
        raise ValueError(f'Expected exactly one occurrence of {target!r}')
    return text.replace(target, replacement)


def install(target, linear, roleplay, seconds, allocations=False):
    """Compile the deterministic NPC provider only into a temporary copy of the server."""
    shutil.copytree('server/target/quarkus-app', target)
    source = Path('server/src/main/java/org/jadv/server/inventory/Possessions.java').read_text()
    npc = target / 'Possessions.java'
    npc.write_text(source[:source.rindex('}')] + ("""
    @Override public java.util.List<org.jadv.protocol.terrain.Point> residents() {
        var list=new java.util.ArrayList<org.jadv.protocol.terrain.Point>();
        for (int i=0;i<999;i++) list.add(i<6?new org.jadv.protocol.terrain.Point(10+3*i,12):
                new org.jadv.protocol.terrain.Point(102.5+122*(i%32),102.5+122*(i/32)));
        return list;
    }
}
""").replace("i<999", "i<997" if roleplay else "i<999"))
    cp = os.pathsep.join(str(target / name / '*') for name in ['app','lib/main','lib/boot'])

    def compile_into(path, archive):
        classes = target / path.stem
        classes.mkdir()
        compiler = ['-proc:none', '-cp', cp]
        if 'lombok.' in path.read_text():
            # Use only the same compile-time processor as the packaged world. Never copy it into the test service.
            version = re.search(r'<lombok.version>([0-9.]+)</lombok.version>', Path('pom.xml').read_text())[1]
            jar = Path.home()/'.m2/repository/org/projectlombok/lombok'/version/f'lombok-{version}.jar'
            if hashlib.sha256(jar.read_bytes()).hexdigest() != '85477a4655ebb2c074a9099cfb749be454449fee564d4282610df1b85f7c508b':
                raise ValueError('Check the approved Lombok processor before instrumenting model classes')
            compiler = ['-processorpath', jar, '-cp', cp + os.pathsep + str(jar)]
        subprocess.run(['javac', *compiler, '-d', classes, path], check=True, timeout=90)
        subprocess.run(['jar','uf',next(target.glob(archive)),'-C',classes,'.'],check=True,timeout=90)

    compile_into(npc, 'app/server-*.jar')
    if roleplay:
        # Only the disposable test copy includes the meadow meeting point and periodic effects.
        worlds = target / 'Worlds.java'
        text = Path('server/src/main/java/org/jadv/server/simulation/Worlds.java').read_text()
        text = replace_once(text, 'boolean smith() { return "drachenwiese".equals(level); }',
                            'boolean smith() { return original; }')
        text = replace_once(text, 'occupy(hero.id(),area,visit);', """
        occupy(hero.id(),area,visit);
        var timed=accounts.getPossessions().effects(hero.id(),clock.millis());
        for (String kind:List.of("heal","group.position"))
            timed.apply(new org.jadv.server.character.Effects.Rule(kind,1,kind,kind,org.jadv.server.character.Effects.Basis.INSTANCE,180000,
                    kind.equals("heal")?1000:0,1,org.jadv.server.character.Effects.Repeat.REFRESH,org.jadv.server.character.Effects.Scope.PER_CASTER,
                    1,false,true,false),hero.id(),hero.id());
        """)
        if seconds > 15:
            text = replace_once(text, 'org.jadv.server.character.Effects.Basis.INSTANCE,180000,', f'org.jadv.server.character.Effects.Basis.INSTANCE,{(seconds+165)*1000},')
        text = replace_once(text, 'if (run==null && target.party.population()>=capacity) throw new IllegalArgumentException("Gebiet voll.");',
                            """if (run==null && target.party.population()>=capacity) {
            de.jadventure.world.LoadViews.refusal();
            throw new IllegalArgumentException("Gebiet voll.");
        }""")
        worlds.write_text(text)
        world = Path('world/src/main/java/de/jadventure/world')
        server = Path('server/src/main/java/org/jadv/server')
        world_jar = 'lib/main/org.jadv.world-*.jar'
        compile_into(Path('world/src/test/java/de/jadventure/world/LoadViews.java'), world_jar)
        compile_into(worlds, 'app/server-*.jar')

        def instrument(path, edits, archive):
            source = path.read_text()
            for old, new in edits:
                source = replace_once(source, old, new)
            copy = target / path.name
            copy.write_text(source)
            compile_into(copy, archive)

        instrument(world/'perception/model/Sight.java', [
            ('rays.increment();','rays.increment(); de.jadventure.world.LoadViews.trace(1);'),
            ('rays.add(result.rays());','rays.add(result.rays()); de.jadventure.world.LoadViews.trace(result.rays());')], world_jar)
        instrument(world/'simulation/facade/Party.java', [
            ('released(this,hit);', 'released(this,hit); de.jadventure.world.LoadViews.strike();'),
            ('var audience=self.audience;', """var audience=self.audience;
        var history=geometry.getRegions().getChanges();
        long endpoints=history.checked(), poses=history.poses();"""),
            ('return new Updates.Observation(feedback,audience.advance()', """de.jadventure.world.LoadViews.checks(history.checked()-endpoints,history.poses()-poses);
            return new Updates.Observation(feedback,audience.advance()"""),
            ('self.donors=grants;', """self.donors=grants;
        de.jadventure.world.LoadViews.checks(history.checked()-endpoints,history.poses()-poses);"""),
            ('var floor=floor(self,audience!=null);', '''long priorCandidates=candidatesTested;
        var floor=floor(self,audience!=null);'''),
            ('var local=itemsNear(self);', 'de.jadventure.world.LoadViews.floor(); var local=itemsNear(self);'),
            ('visible+=actors.size()+ground.size();', '''visible+=actors.size()+ground.size();
        de.jadventure.world.LoadViews.work(candidatesTested-priorCandidates,
                stock.pieces().size()+walkers.size()+residents.size()+1+(beacon==null?0:1));''')], world_jar)
        instrument(server/'simulation/LevelLoop.java', [
            ('admission.record(entered-start);', '''admission.record(entered-start);
                de.jadventure.world.LoadViews.admitted(start,entered);''')], 'app/server-*.jar')
        instrument(world/'movement/Timings.java', [
            ('private long maximum;', '''private long maximum;
    /** Enable measurement after the first transaction report, before the start signal. */
    private boolean transactions;'''),
            ('var sorted=Arrays.copyOf(samples,', '''if (name.equals("Transaktionen")) transactions=true;
        var sorted=Arrays.copyOf(samples,'''),
            ('if (nanos>50_000_000) late++;', '''if (nanos>50_000_000) late++;
        if (transactions) de.jadventure.world.LoadViews.completed("transactions",nanos);''')], world_jar)
        instrument(server/'session/facade/Sessions.java', [
            ('''if (!accepting() || accounts.getDatabase().fence()!=null &&
                                population()>=accounts.getGameplay().capacity()-seats.size(clock.millis())) throw busy();''',
             '''if (!accepting()) throw busy();
                        if (accounts.getDatabase().fence()!=null &&
                                population()>=accounts.getGameplay().capacity()-seats.size(clock.millis())) {
                            de.jadventure.world.LoadViews.refusal();
                            throw busy();
                        }'''),
            ('steps.record(elapsed);', '''steps.record(elapsed);
                    de.jadventure.world.LoadViews.completed(level.party().level(),elapsed);'''),
            ('+writes.report()+bookings.report()', r'''+"Allocated "+de.jadventure.world.LoadViews.allocated()+"\n"
                    +writes.report()+bookings.report()'''),
            ('boolean suspended=level.loop().paused() || paused();', '''de.jadventure.world.LoadViews.begin(groups.require(binding.selected).name());
        boolean suspended=level.loop().paused() || paused();'''),
            ('binding.windowStay=worlds.stay(binding.selected);', '''de.jadventure.world.LoadViews.compare(view,window,observation.steady(),observation.expired());
        binding.windowStay=worlds.stay(binding.selected);''')], 'app/server-*.jar')
        actor = [('Thread.startVirtualThread(this::run);', 'Thread.ofPlatform().daemon().start(this::run);')] if allocations else []
        instrument(server/'adapter/socket/Peer.java', actor + [
            ('try { return state.handle(request,sessions); }', '''try {
                de.jadventure.world.LoadViews.clear();
                allocation=de.jadventure.world.LoadViews.memory();
                return state.handle(request,sessions);
            }'''),
            ('private int burst;', '''private int burst;
    /** Dispatch allocation counter, unsupported on virtual threads. */
    private long allocation;
    /** Commit recipient counters only after actual delivery. */
    private Runnable delivered=()->{};'''),
            ('long id=packet.request();', '''long id=packet.request();
        if ("frame".equals(packet.operation())) {
            var receiver=de.jadventure.world.LoadViews.recipient();
            long start=allocation;
            int size=bytes.length;
            delivered=()->receiver.sent(packet.play(),size,start,
                    streaming?window.outstanding()+1:0,streaming?window.bytes()+size:0);
        }
        de.jadventure.world.LoadViews.clear();'''),
            ('ByteString.copyFrom(bytes)));','''ByteString.copyFrom(bytes)));
        if ("frame".equals(packet.operation()) && !streaming) delivered.run();'''),
            ('if (wire.kind()==FINISH && chunk.view && staged!=null)', '''if (wire.kind()==FINISH && chunk.view && !streaming) delivered.run();
        if (wire.kind()==FINISH && chunk.view && staged!=null)'''),
            ('window.sent(publication.delta,publication.size,System.nanoTime());',
             'delivered.run(); window.sent(publication.delta,publication.size,System.nanoTime());')], 'app/server-*.jar')
    if linear:
        party = target / 'Party.java'
        text = Path('world/src/main/java/de/jadventure/world/simulation/facade/Party.java').read_text()
        for method, result in [('residentsNear','residents'), ('itemsNear','stock.pieces().values().stream().filter(item->item.position()!=null).toList()')]:
            start = text.index('{', text.index(' '+method+'(Walker self)'))
            end = text.index('\n    }',start)
            text = text[:start]+'{\n        return '+result+';'+text[end:]
        party.write_text(text)
        compile_into(party, 'lib/main/org.jadv.world-*.jar')



def load_options(arguments):
    """Treat unsupported durations and misspelled test flags as errors."""
    import argparse
    parser = argparse.ArgumentParser(allow_abbrev=False)
    parser.add_argument('--postgres', action='store_true')
    parser.add_argument('--rpg-load', action='store_true')
    counts = parser.add_mutually_exclusive_group()
    counts.add_argument('--smoke', action='store_true')
    counts.add_argument('--players', type=int, choices=(10, 50, 100))
    parser.add_argument('--workload', choices=('idle', 'move', 'roleplay', 'overload'), default='roleplay')
    parser.add_argument('--layout', choices=('single', 'local', 'shared', 'split'), default='single')
    parser.add_argument('--exercise', action='store_true')
    parser.add_argument('--pressure', action='store_true')
    parser.add_argument('--combat', action='store_true')
    parser.add_argument('--allocations', action='store_true')
    parser.add_argument('--seconds', type=int, choices=(15, 30, 300, 3600, 28800), default=15)
    parser.add_argument('--stagger', action='store_true')
    parser.add_argument('--delay', action='store_true')
    parser.add_argument('--pull', action='store_true')
    parser.add_argument('--overview', action='store_true')
    args = parser.parse_args(arguments)
    if args.layout in ('shared', 'split') and not args.postgres:
        parser.error('Two services require a disposable PostgreSQL cluster')
    if args.allocations and (args.seconds > 30 or args.workload != 'roleplay'):
        parser.error('Platform thread allocation comparisons require a short role play window')
    if args.seconds >= 3600:
        if not args.players:
            parser.error('Select a single population for an endurance run')
        args.exercise = True
    if args.exercise:
        args.combat = True
    if args.combat and (args.workload != 'roleplay' or args.pull):
        parser.error('A targeted fight requires streaming role play')
    if args.pressure and not args.exercise:
        parser.error('Pressure phases require the extended role play')
    if args.exercise and (args.workload != 'roleplay' or args.seconds < 30):
        parser.error('Repeated operations need at least 30 seconds of role play')
    if args.exercise and args.layout == 'single':
        parser.error('Choose local, shared or split for map changes')
    if args.pull and (args.exercise or args.workload != 'roleplay' or args.layout != 'single'):
        parser.error('Use the separate single map role play reference for pull')
    return args


@dataclass(frozen=True)
class Scenario:
    """Admission and proof requirements for one fresh deployment."""
    count: int
    away: int = 0
    pressure: bool = False
    populated: bool = True
    streaming: bool = True
    workload: str = 'roleplay'
    remote: bool = False
    allocations: bool = False


def counters(snapshot):
    """Combine per-level values but never multiply a shared JVM counter by the level count."""
    result = {}
    for key in ('Kandidaten','Sichtbar','Sichtlinien','Anfragen','Eingangsbytes','Ausgangsbytes'):
        values = list(map(int, re.findall(key+r' (\d+)', snapshot)))
        if not values:
            raise AssertionError('Missing counter ' + key)
        result[key] = sum(values) if key in ('Kandidaten','Sichtbar') else max(values)
    return result


def readings(operators, label):
    """Measure each node's own response interval on the controller's clock."""
    data = {}
    for side, admin in operators.items():
        snapshot = admin.metrics()
        data[side] = time.monotonic(), snapshot
        print(('west ' if side == 'west' else '')+label, snapshot, flush=True)
    return data


def rates(initial, final, population):
    """Report each node separately before normalising the sum by the total offered population."""
    totals = {}
    for side, (end, current) in final.items():
        start, previous = initial[side]
        elapsed = end-start
        print(('west ' if side == 'west' else '')+'counter interval seconds', elapsed, flush=True)
        before = counters(previous)
        for key, value in counters(current).items():
            delta = value-before[key]
            if delta < 0:
                raise AssertionError('Counter reset during measurement: '+key)
            print('counter', side, key, delta, 'per second', round(delta/elapsed, 3), flush=True)
            count, rate = totals.get(key, (0, 0.0))
            totals[key] = count+delta, rate+delta/elapsed
    for key, (delta, rate) in totals.items():
        print(key, delta, 'per player/s', round(rate/population, 2), flush=True)


def pulse(side, elapsed, snapshot):
    """Report actual sample time and bounded pressure indicators without sensitive fields."""
    def value(label):
        match = re.search(label+r' (-?\d+)', snapshot)
        return int(match[1]) if match else -1

    def highest(label):
        return max(map(int, re.findall(label+r' (\d+)', snapshot)), default=0)

    print('pulse', side, 'elapsed=%.3f' % elapsed, 'heap='+str(value('Heapbytes')),
          'allocated='+str(value('Allocated')), 'queue='+str(highest('Eingang')),
          'peak='+str(highest('Spitze')), 'ticks='+str(highest('Takt')), 'paused='+str(highest('Pausen')),
          'behind='+str(highest('Rückstand')), 'saveMs='+str(value('Speicherrückstand ms')),
          'inventory='+str(value('Inventaraufträge')), 'writes='+str(value('Schreibaufträge')),
          'visits='+str(value('Aufenthalte')), 'users='+str(value('Spieler')),
          'stored='+str(value('Gesamtbestand')), flush=True)


def check_population(main, west, scenario):
    """Confirm real admissions before starting the deadline, including cross-server destinations."""
    count, away = scenario.count, scenario.away
    if scenario.remote != bool(west):
        raise AssertionError('Unexpected server count')
    current = (main, west) if west else (main,)
    for metrics, expected, wizards in ((main, count-away if west else count, 2), (west, away, 0)):
        if not metrics:
            continue
        players = re.search(r'^Verbindungen (\d+) Spieler (\d+) Pausiert (\d+) Magier (\d+)$', metrics, re.M)
        if not players or tuple(map(int, players.groups())) != (expected, expected, 0, wizards):
            raise AssertionError('Unexpected active characters')
        if scenario.populated and not re.search(rf'Gruppenposition {expected}$', metrics, re.M):
            raise AssertionError('Missing active grants')
    if 'Gesamtbestand 10000' not in main.splitlines():
        raise AssertionError('Unexpected seed')
    pieces = [tuple(map(int, match)) for metrics in current
              for match in re.findall(r'\bNPC (\d+) Stücke (\d+)$', metrics, re.M)]
    # The second map has its own dragon. Offline inventories are outside the active levels.
    expected = 10_000 - (100 + (4 if scenario.pressure else 0) - count) * 8
    if (not pieces or max(n for n, _ in pieces) != 1000 or sum(m for _, m in pieces) != expected):
        raise AssertionError('Population mismatch')


def verify_views(sync, scenario):
    """Fail closed if any recipient or server-side probe was lost."""
    remote, workload = scenario.remote, scenario.workload
    guests = {f'Guest{i}' for i in range(scenario.count)}
    nodes = [('main', 'views')]
    if remote:
        nodes.append(('west', 'views-west'))
    seen = set()
    for side, source in nodes:
        local = set()
        for line in (sync/source).read_text().splitlines():
            name, *entries = line.split()
            if (name not in guests and not (scenario.pressure and name == 'Guest100' and side == 'main')) or name in local:
                raise AssertionError('Unknown or duplicate guest')
            local.add(name)
            values = {key: int(value) for key, value in (pair.split('=') for pair in entries)}
            if name == 'Guest100':
                if any(values.values()):
                    raise AssertionError('Excess player admitted before the end of the window')
                continue
            # A traveller may have visited only before the start signal on this server.
            if remote and not any(values.values()):
                continue
            stationary = workload == 'idle' or (name == 'Guest0' and workload != 'move')
            check_view(values, line, scenario.streaming, workload == 'roleplay' and name == 'Guest5', stationary)
            if scenario.allocations and values['events'] and values['allocated'] <= 0:
                raise AssertionError('Missing platform allocation counter')
            seen.add(name)
            print('view', line, 'west='+str(int(side == 'west')), flush=True)
    if guests - seen:
        raise AssertionError('Missing views: ' + str(sorted(guests - seen)))


def check_view(values, line, streaming, resumed, stationary=False):
    """Compare counts produced by a single level writer and its outbound transport."""
    silent = streaming and stationary and not values['events']
    if silent and (any(values[key] for key in ('credits','unacknowledged','bytes','full'))
                   or values['waitCount'] < 1):
        raise AssertionError('Inconsistent quiet stream: ' + line)
    if streaming and not silent and (not 1 <= values['credits'] <= 4 or not 1 <= values['unacknowledged'] <= 524288):
        raise AssertionError('Invalid outstanding views: ' + line)
    metrics = ('wait','build','interval')
    if (any(key+suffix not in values for key in metrics for suffix in ('Count','Ns','MaxNs'))
            or values['waitCount'] != values['buildCount'] or values['waitCount'] < values['events']
            or not streaming and values['waitCount'] != values['events']
            or values['intervalCount'] != values['waitCount'] - 1
            or any(not 0 <= values[key+'MaxNs'] <= values[key+'Ns'] for key in metrics)):
        raise AssertionError('Incomplete frame timings: ' + line)
    if (min(values['builds'], values['reused'], values['floors'], values['expired'],
            values['endpoints'], values['poses']) < 0
            or values['floors'] > values['builds'] or values['expired'] > values['builds']
            or values['builds'] + values['reused'] < values['buildCount']
            or (resumed and values['full'] < 1)):
        raise AssertionError('Fresh projection missing on resume')
    if (not silent and min(values['events'], values['bytes']) <= 0
            or min(values['candidates'], values['rays']) < 0
            or (values['candidates'] == 0) != (values['builds'] == 0)
            or (values['builds'] == 0 and (values['reference'] or values['rays'] or not values['poses']))
            or values['avoided'] != values['reference'] - values['candidates']
            or values['avoided'] < 0):
        raise AssertionError('Invalid projection counters: ' + line)


def series(temp, foreground, base, settings, start, url, web, options=None):
    """The caller must supply a foreground test driver. No game launcher implements it."""
    roleplay = options is not None
    options = options or load_options([])
    variants = ('indexed',) if roleplay else ('linear', 'indexed')
    counts = (options.players,) if options.players else (10,) if options.smoke else (10, 50, 100)
    layout, workload, seconds = options.layout, options.workload, options.seconds
    stagger, delay, pull = options.stagger, options.delay, options.pull
    exercise = options.exercise
    secret = secrets.token_urlsafe(24)
    pg = settings['JADV_DB_PROFILE'] == 'postgresql'
    remote = layout in ('shared', 'split')
    pressure = options.pressure or workload == 'overload' or seconds == 28800
    settings = dict(settings, JADV_TEST_LAYOUT=layout, JADV_TEST_PRESSURE='yes' if pressure else 'no',
                    JADV_TEST_EXERCISE='yes' if exercise else 'no')
    stores = Stores(settings, layout == 'split') if pg else None
    seed_store(temp,settings,secret,roleplay=roleplay)
    for variant in variants:
        target = temp / variant
        install(target,variant=='linear',roleplay,seconds,options.allocations)
        for n in counts:
            # Signal files and writable profiles must not change the packaged installation.
            sync = temp / (variant + '-' + str(n))
            sync.mkdir()
            runtime = dict(settings,JADV_ACCOUNT_LEVEL='grenzland',JAVA_TOOL_OPTIONS='-Xmx2g')
            if stores:
                stores.provision(runtime, 'load_' + variant + str(n))
            else:
                shutil.copyfile(temp/'seed.mv.db',sync/'test.mv.db')
                runtime['JADV_DB_PATH'] = str(sync/'test')
            runtime['JADV_TEST_SYNC'] = str(sync)
            print('scenario',settings['JADV_DB_PROFILE'],variant,n,seconds,'stagger',stagger,'delay',delay,
                  'delivery','pull' if pull or not roleplay else 'push',flush=True)
            services = Deployment()
            jar = target/'quarkus-run.jar'
            away = 0 if layout == 'single' else min(n//2-int(exercise and pressure), max(0, n-10))
            scenario = Scenario(n, away, pressure, roleplay, roleplay and not pull, workload, remote, options.allocations)
            if pressure:
                runtime['JADV_LEVEL_CAPACITY'] = str(n-away)
            print('profile', workload, layout, 'away', away, 'exercise', exercise, 'pressure', pressure, 'combat', options.combat,
                  'allocations', options.allocations, flush=True)
            children = []

            def wait_for(marker, limit=90):
                deadline = time.monotonic() + limit
                while not (sync/marker).exists():
                    if time.monotonic()>deadline or any(child.poll() is not None for child in children):
                        raise RuntimeError('Lost participant before '+marker)
                    time.sleep(.01)

            try:
                if remote:
                    west = cluster(runtime, jar, url)
                    services.launch(start, west, jar, 'west', 'LoadWest', secret)
                services.launch(start, runtime, jar, 'main', 'LoadAdmin', secret)
                operator = services.operators['main']
                client = dict(base,JADV_TEST_SECRET=secret,JADV_TEST_RPG='yes' if roleplay else 'no',JADV_TEST_SYNC=str(sync),JADV_TEST_NEXT='',JAVA_TOOL_OPTIONS='-Duser.home='+str(sync))
                client.update(JADV_TEST_COMBAT='yes' if options.combat else 'no',
                              JADV_TEST_WORKLOAD=workload, JADV_TEST_AWAY=str(away), JADV_TEST_LAYOUT=layout,
                              JADV_TEST_PRESSURE=settings['JADV_TEST_PRESSURE'], JADV_TEST_EXERCISE=settings['JADV_TEST_EXERCISE'],
                              JADV_TEST_SECONDS=str(seconds), JADV_TEST_STAGGER='yes' if stagger else 'no',
                              JADV_TEST_DELAY='yes' if delay else 'no',
                              JADV_TEST_PULL='yes' if pull or not roleplay else 'no')
                children.append(foreground(url, client))
                wait_for('visible')
                path = os.pathsep.join(['client/target/lib/*','client/target/test-classes'])
                # Keep the two JVMs and operator from interleaving partial lines.
                with (sync/'driver').open('w') as stream:
                    children.append(subprocess.Popen(['java','-cp',path,'org.jadv.client.LoadCheck',url,str(n)],
                                                     env=client, stdout=stream))
                wait_for('ready', 240)
                initial = readings(services.operators, 'initial')
                check_population(initial['main'][1], initial.get('west', (None, ''))[1], scenario)
                started = time.monotonic()
                (sync/'begin').touch()
                # JADV-155. Keep the same operator, timing grid and legacy metrics in both windows.
                reads = []
                for i in range(1, seconds):
                    if any(child.poll() is not None for child in children):
                        raise RuntimeError('Participant lost during measurement')
                    time.sleep(max(0, started+i-time.monotonic()))
                    if i % 3 == 0 or pressure and i % 3600 in (1, 2, 4, 5, 7, 8):
                        for side, admin in services.operators.items():
                            snapshot = admin.metrics()
                            pulse(side, time.monotonic()-started, snapshot)
                    if options.overview:
                        before = time.monotonic_ns()
                        page = operator.request('/admin/operations')
                        reads.append(time.monotonic_ns()-before)
                        if 'Sollfassung' not in page or 'Proben' not in page:
                            raise AssertionError('Missing dashboard')
                print('overview requests', len(reads), 'total ns', sum(reads), 'maximum ns', max(reads, default=0), flush=True)
                wait_for('sample', 45)
                final = readings(services.operators, 'final')
                for side, (measured, sample) in final.items():
                    pulse(side, measured-started, sample)
                rates(initial, final, n)
                (sync/'done').touch()
                for child in children:
                    if child.wait(timeout=45):
                        raise AssertionError('Driver failed')
                print((sync/'driver').read_text(), end='', flush=True)
                children.clear()
                time.sleep(1)
                for side, admin in services.operators.items():
                    sample = admin.metrics()
                    print(('west ' if side == 'west' else '')+'after', sample.split('Schritte')[0], flush=True)
                    print('teardown', side, 'heap', re.search(r'Heapbytes (\d+)', sample)[1], flush=True)
                services.stop(sync)
                if roleplay:
                    strikes = refusals = 0
                    for side in services.operators:
                        path = sync/('durations-west' if side == 'west' else 'durations')
                        for row in path.read_text().splitlines():
                            if row.startswith('refusals='):
                                refusals += int(row.split('=')[1])
                                print('capacity', side, row, flush=True)
                            elif row.startswith('strikes='):
                                strikes += int(row.split('=')[1])
                                print('combat', side, row, flush=True)
                            else:
                                print('duration', side, row, flush=True)
                    if refusals != (4*((seconds+3599)//3600) if pressure else 0):
                        raise AssertionError('Capacity evidence mismatch')
                    if options.combat and not strikes:
                        raise AssertionError('No resolved attack')
                    verify_views(sync, scenario)
            finally:
                try:
                    stop_all(*children)
                finally:
                    services.close()
                    if children and (sync/'driver').is_file():
                        print((sync/'driver').read_text(), end='', flush=True)
